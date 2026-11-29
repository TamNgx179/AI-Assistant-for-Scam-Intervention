import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import * as Clipboard from 'expo-clipboard';
import { Alert, type AlertButton } from 'react-native';

import type { Transfer } from '@/api/transferTypes';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { TransferDetailScreen } from '../TransferDetailScreen';

const params = (Router as unknown as { __params: Record<string, string> }).__params;
const ID = '3f1c2a4e-8b7d-4c3a-9e2f-1a2b3c4d5e6f';
const PATH = '/v1/transfers/' + ID;
const later = () => new Date(Date.now() + 3_600_000).toISOString();

const held = (overrides: Partial<Transfer> = {}): Transfer => ({
  id: ID,
  direction: 'OUT',
  status: 'HELD',
  amountMinor: 5_000_000,
  note: 'đặt cọc',
  version: 3,
  createdAt: '2026-11-28T03:00:00Z',
  counterparty: { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null },
  hold: { reason: 'BEHAVIOUR_RISK', mode: 'AI', firstQuestion: 'Ai yêu cầu bạn chuyển khoản này?', expiresAt: later() },
  intervention: { status: 'ACTIVE', mode: 'AI', turn: { seq: 1, question: 'Ai yêu cầu bạn chuyển khoản này?' }, canRelease: false },
  ...overrides,
});

const enterPin = async (pin: string) => fireEvent.changeText(screen.getByLabelText('Nhập mã PIN để xác nhận'), pin);

beforeEach(() => {
  jest.restoreAllMocks();
  for (const key of Object.keys(params)) delete params[key];
  params.id = ID;
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('held transfer', () => {
  // AC-7
  it('shows the current question and sends a bounded answer for that turn', async () => {
    const api = fakeServer().install();
    api.on('GET', PATH, { status: 200, body: held() }).on('POST', PATH + '/answers', {
      status: 200,
      body: held({ version: 4, intervention: { status: 'ACTIVE', mode: 'AI', turn: { seq: 2, question: 'Bạn đã gặp người nhận chưa?' }, canRelease: false } }),
    });
    await renderScreen(<TransferDetailScreen />);

    expect(await screen.findByText('Ai yêu cầu bạn chuyển khoản này?')).toBeTruthy();
    expect(screen.getByText('Tiền chưa bị trừ. Bạn có thể kiểm tra lại với trợ lý hoặc huỷ lệnh này.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Gửi câu trả lời' })).toBeDisabled();
    const field = screen.getByLabelText('Câu trả lời của bạn');
    expect(field.props.maxLength).toBe(500);
    await fireEvent.changeText(field, '  Người bán trên mạng  ');
    expect(screen.getByText('19/500 ký tự')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi câu trả lời' }));

    expect(await screen.findByText('Bạn đã gặp người nhận chưa?')).toBeTruthy();
    expect(api.calls('POST', PATH + '/answers')[0].body).toEqual({ turnSeq: 1, answer: 'Người bán trên mạng' });
    expect(screen.getByLabelText('Câu trả lời của bạn').props.value).toBe('');
  });

  // EC-5
  it('reports a turn conflict and reloads instead of resending', async () => {
    const api = fakeServer().install();
    api.on('GET', PATH, { status: 200, body: held() }).on('POST', PATH + '/answers', { status: 409, body: { code: 'TURN_CONFLICT' } });
    await renderScreen(<TransferDetailScreen />);
    await fireEvent.changeText(await screen.findByLabelText('Câu trả lời của bạn'), 'Tôi tự chuyển');
    const loads = api.calls('GET', PATH).length;
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi câu trả lời' }));

    expect(await screen.findByText('Câu hỏi đã thay đổi. Hãy tải lại trước khi trả lời.')).toBeTruthy();
    expect(api.calls('POST', PATH + '/answers')).toHaveLength(1);
    await waitFor(() => expect(api.calls('GET', PATH).length).toBeGreaterThan(loads));
  });

  // AC-8
  it('releases with the PIN and the version it saw, once', async () => {
    const api = fakeServer().install();
    api
      .on('GET', PATH, { status: 200, body: held({ intervention: { status: 'DONE', mode: 'AI', canRelease: true } }) })
      .on('POST', PATH + '/release', { status: 200, body: held({ status: 'RELEASED', version: 4, hold: undefined, intervention: undefined }) });
    await renderScreen(<TransferDetailScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Xác nhận lại bằng PIN' }));
    expect(screen.getByRole('button', { name: 'Xác nhận chuyển tiền' })).toBeDisabled();
    await enterPin('135792');

    expect(await screen.findByText('Giao dịch đã hoàn tất.')).toBeTruthy();
    expect(api.calls('POST', PATH + '/release').map((call) => call.body)).toEqual([{ expectedVersion: 3, pin: '135792' }]);
    expect(screen.queryByRole('button', { name: 'Huỷ lệnh chuyển' })).toBeNull();
  });

  // EC-5
  it('does not retry a release that hit a version conflict', async () => {
    const api = fakeServer().install();
    api
      .on('GET', PATH, { status: 200, body: held({ intervention: { status: 'DONE', mode: 'AI', canRelease: true } }) })
      .on('POST', PATH + '/release', { status: 409, body: { code: 'VERSION_CONFLICT' } });
    await renderScreen(<TransferDetailScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Xác nhận lại bằng PIN' }));
    await enterPin('135792');

    expect(await screen.findByText('Lệnh vừa được cập nhật. Vui lòng tải lại.')).toBeTruthy();
    expect(api.calls('POST', PATH + '/release')).toHaveLength(1);
  });

  // AC-8
  it('cancels after the user confirms', async () => {
    jest.spyOn(Alert, 'alert').mockImplementation((_t, _m, buttons?: AlertButton[]) => {
      buttons?.find((button) => button.style === 'destructive')?.onPress?.();
    });
    const api = fakeServer().install();
    api.on('GET', PATH, { status: 200, body: held() }).on('POST', PATH + '/cancel', { status: 200, body: held({ status: 'CANCELLED', version: 4 }) });
    await renderScreen(<TransferDetailScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Huỷ lệnh chuyển' }));

    expect(await screen.findByText('Lệnh đã kết thúc, không thể xác nhận chuyển tiền từ lệnh này.')).toBeTruthy();
    expect(api.calls('POST', PATH + '/cancel')[0].body).toEqual({ expectedVersion: 3 });
  });

  // AC-8
  it('stops offering actions once the hold has expired', async () => {
    fakeServer()
      .install()
      .on('GET', PATH, { status: 200, body: held({ hold: { reason: 'BEHAVIOUR_RISK', mode: 'AI', firstQuestion: 'q', expiresAt: '2026-01-01T00:00:00Z' } }) });
    await renderScreen(<TransferDetailScreen />);

    expect(await screen.findByText('Hạn xác minh đã qua. Hệ thống đang cập nhật trạng thái; lệnh không thể chuyển tiếp.')).toBeTruthy();
    expect(screen.queryByLabelText('Câu trả lời của bạn')).toBeNull();
  });
});

describe('receipt', () => {
  // AC-8 (MoMo-style receipt)
  it('shows a completed transfer as a receipt with labelled rows, a copyable id and send-again', async () => {
    (Router.router.replace as jest.Mock).mockClear();
    fakeServer()
      .install()
      .on('GET', PATH, { status: 200, body: held({ status: 'RELEASED', hold: undefined, intervention: undefined }) });
    await renderScreen(<TransferDetailScreen />);

    expect(await screen.findByText('Chuyển tiền thành công')).toBeTruthy();
    expect(screen.getByText('−5.000.000 ₫')).toBeTruthy();
    expect(screen.getByText('Người nhận')).toBeTruthy();
    expect(screen.getByText('@lan.anh')).toBeTruthy();
    expect(screen.getByText('9876 543 210')).toBeTruthy();
    expect(screen.getByText('Ví Secure Shark')).toBeTruthy();
    expect(screen.getByText('đặt cọc')).toBeTruthy();

    await fireEvent.press(screen.getByRole('button', { name: 'Sao chép mã giao dịch ' + ID }));
    expect(Clipboard.setStringAsync).toHaveBeenCalledWith(ID);

    await fireEvent.press(screen.getByRole('button', { name: 'Chuyển thêm' }));
    expect(Router.router.replace).toHaveBeenCalledWith({ pathname: '/transfer/amount', params: { account: '9876543210' } });
  });

  // AC-8: a held transfer has not moved money, so no sign and no send-again
  it('shows a held amount without a sign and keeps the verification actions as buttons', async () => {
    fakeServer().install().on('GET', PATH, { status: 200, body: held() });
    await renderScreen(<TransferDetailScreen />);

    expect(await screen.findByText('5.000.000 ₫')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Tải lại' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Huỷ lệnh chuyển' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Chuyển thêm' })).toBeNull();
  });
});

describe('other states', () => {
  // AC-8
  it('shows a received transfer as final', async () => {
    fakeServer()
      .install()
      .on('GET', PATH, { status: 200, body: held({ direction: 'IN', status: 'RELEASED', hold: undefined, intervention: undefined }) });
    await renderScreen(<TransferDetailScreen />);
    expect(await screen.findByText('Nhận tiền thành công')).toBeTruthy();
    expect(screen.getByText('Bạn đã nhận được tiền.')).toBeTruthy();
  });

  // EC-6
  it('refuses a malformed id without calling the server', async () => {
    params.id = '../admin';
    const api = fakeServer().install();
    await renderScreen(<TransferDetailScreen />);
    expect(screen.getByText('Mã giao dịch không hợp lệ.')).toBeTruthy();
    expect(api.requests).toHaveLength(0);
  });
});

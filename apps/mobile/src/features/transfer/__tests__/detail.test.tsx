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

beforeEach(() => {
  jest.restoreAllMocks();
  for (const key of Object.keys(params)) delete params[key];
  params.id = ID;
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('held transfer', () => {
  // P21 AC-5: the form is gone; the chat with the assistant continues the verification
  // P23c AC-5 / D-4 (b): the receipt explains the hold; the chat opens only from the button.
  it('explains the hold and opens the verification chat only from its button', async () => {
    (Router.router.push as jest.Mock).mockClear();
    fakeServer().install().on('GET', PATH, { status: 200, body: held() });
    await renderScreen(<TransferDetailScreen />);

    expect(await screen.findByText('Đang tạm giữ để kiểm tra')).toBeTruthy();
    expect(screen.getByText('Tiền chưa bị trừ khỏi ví')).toBeTruthy();
    expect(screen.getByText(/Secure Shark tạm giữ lệnh này để kiểm tra an toàn\. .*Nếu không làm gì, lệnh tự huỷ lúc/)).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Huỷ lệnh' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Về ví' })).toBeTruthy();
    expect(Router.router.push).not.toHaveBeenCalledWith(expect.objectContaining({ pathname: '/verify/[id]' }));
    expect(screen.queryByLabelText('Câu trả lời của bạn')).toBeNull();
    expect(screen.queryByText('Ai yêu cầu bạn chuyển khoản này?')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Xác nhận lại bằng PIN' })).toBeNull();

    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục xác minh với trợ lý' }));
    expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/verify/[id]', params: { id: ID } });
  });

  // AC-8
  it('cancels after the user confirms', async () => {
    jest.spyOn(Alert, 'alert').mockImplementation((_t, _m, buttons?: AlertButton[]) => {
      buttons?.find((button) => button.style === 'destructive')?.onPress?.();
    });
    const api = fakeServer().install();
    api.on('GET', PATH, { status: 200, body: held() }).on('POST', PATH + '/cancel', { status: 200, body: held({ status: 'CANCELLED', version: 4 }) });
    await renderScreen(<TransferDetailScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Huỷ lệnh' }));

    expect(await screen.findByText('Lệnh đã kết thúc, không thể xác nhận chuyển tiền từ lệnh này.')).toBeTruthy();
    expect(api.calls('POST', PATH + '/cancel')[0].body).toEqual({ expectedVersion: 3 });
  });

  // AC-8
  it('stops offering actions once the hold has expired', async () => {
    fakeServer()
      .install()
      .on('GET', PATH, { status: 200, body: held({ hold: { reason: 'BEHAVIOUR_RISK', mode: 'AI', firstQuestion: 'q', expiresAt: '2026-01-01T00:00:00Z' } }) });
    await renderScreen(<TransferDetailScreen />);

    expect(await screen.findByText('Lệnh đã hết thời gian tạm giữ nên không thể chuyển tiếp. Hệ thống đang cập nhật trạng thái.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Về ví' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Tiếp tục xác minh với trợ lý' })).toBeNull();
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
    expect(screen.getByRole('button', { name: 'Huỷ lệnh' })).toBeTruthy();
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

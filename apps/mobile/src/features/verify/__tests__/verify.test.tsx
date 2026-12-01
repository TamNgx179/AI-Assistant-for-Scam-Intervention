import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import { Alert, type AlertButton } from 'react-native';

import type { Transfer } from '@/api/transferTypes';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { VerifyChatScreen } from '../VerifyChatScreen';

const params = (Router as unknown as { __params: Record<string, string> }).__params;
const ID = '3f1c2a4e-8b7d-4c3a-9e2f-1a2b3c4d5e6f';
const PATH = '/v1/transfers/' + ID;
const later = () => new Date(Date.now() + 10 * 60_000).toISOString();
const Q1 = 'Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?';
const Q2 = 'Người đang nói chuyện với bạn có bảo bạn giữ máy, giữ bí mật hoặc đọc mã OTP không?';

const held = (overrides: Partial<Transfer> = {}): Transfer => ({
  id: ID,
  direction: 'OUT',
  status: 'HELD',
  amountMinor: 5_000_000,
  note: 'đặt cọc',
  version: 3,
  createdAt: '2026-11-30T03:00:00Z',
  counterparty: { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null },
  hold: { reason: 'SESSION_RISK', mode: 'AI', firstQuestion: Q1, expiresAt: later() },
  intervention: { status: 'OPEN', mode: 'AI', turn: { seq: 1, question: Q1 }, canRelease: false, turns: [] },
  ...overrides,
});

const second = (overrides: Partial<Transfer> = {}) => held({
  version: 3,
  intervention: { status: 'OPEN', mode: 'AI', turn: { seq: 2, question: Q2 }, canRelease: false,
    turns: [{ seq: 1, question: Q1, answer: 'Không có ai' }] },
  ...overrides,
});

/** Replies after release() is called, so the screen can be checked while it waits. */
function deferred(reply: { status: number; body: unknown }) {
  let release: () => void = () => undefined;
  const gate = new Promise<void>((resolve) => { release = resolve; });
  return { handler: async () => { await gate; return reply; }, release: () => release() };
}

const typeAnswer = async (value: string) => fireEvent.changeText(screen.getByLabelText('Câu trả lời cho trợ lý'), value);

beforeEach(() => {
  jest.restoreAllMocks();
  for (const key of Object.keys(params)) delete params[key];
  params.id = ID;
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('verification chat', () => {
  // AC-1, AC-2
  it('shows the hold, asks the first question, and chats answer by answer with a typing indicator', async () => {
    const api = fakeServer().install();
    const reply = deferred({ status: 200, body: second() });
    api.on('GET', PATH, { status: 200, body: held() }).on('POST', PATH + '/answers', reply.handler);
    await renderScreen(<VerifyChatScreen />);

    expect(await screen.findByText(Q1)).toBeTruthy();
    expect(screen.getByText('Tiền chưa bị trừ. Trả lời vài câu hỏi để kiểm tra an toàn.')).toBeTruthy();
    expect(screen.getByText(/^Còn \d+:\d{2}$/)).toBeTruthy();
    expect(screen.getByText('Xác minh giao dịch')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Gửi câu trả lời' })).toBeDisabled();

    await typeAnswer('  Không có ai  ');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi câu trả lời' }));

    // The answer shows at once, with the assistant "typing" until the server replies.
    expect(screen.getByText('Không có ai')).toBeTruthy();
    expect(screen.getByLabelText('Trợ lý đang đọc câu trả lời')).toBeTruthy();
    reply.release();

    expect(await screen.findByText(Q2)).toBeTruthy();
    await waitFor(() => expect(screen.queryByLabelText('Trợ lý đang đọc câu trả lời')).toBeNull());
    expect(api.calls('POST', PATH + '/answers').map((call) => call.body)).toEqual([{ turnSeq: 1, answer: 'Không có ai' }]);
    expect(screen.getAllByText('Không có ai')).toHaveLength(1);
  });

  // AC-2, EC-4: reopening shows every earlier question and answer in order
  it('rebuilds the conversation from the answered turns when reopened', async () => {
    fakeServer().install().on('GET', PATH, { status: 200, body: second() });
    await renderScreen(<VerifyChatScreen />);

    expect(await screen.findByText(Q2)).toBeTruthy();
    expect(screen.getByText(Q1)).toBeTruthy();
    expect(screen.getByText('Không có ai')).toBeTruthy();
  });

  // EC-3
  it('keeps a failed answer with "Gửi lại" and retries the same turn once', async () => {
    const api = fakeServer().install();
    let attempt = 0;
    api.on('GET', PATH, { status: 200, body: held() })
      .on('POST', PATH + '/answers', () => (++attempt === 1 ? 'network-error' : { status: 200, body: second() }));
    await renderScreen(<VerifyChatScreen />);
    await screen.findByText(Q1);

    await typeAnswer('Tôi tự chuyển');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi câu trả lời' }));
    await fireEvent.press(await screen.findByRole('button', { name: 'Gửi lại câu trả lời' }));

    expect(await screen.findByText(Q2)).toBeTruthy();
    expect(api.calls('POST', PATH + '/answers').map((call) => call.body)).toEqual([
      { turnSeq: 1, answer: 'Tôi tự chuyển' }, { turnSeq: 1, answer: 'Tôi tự chuyển' },
    ]);
  });

  // EC-8
  it('limits an answer to 500 characters and sends nothing blank', async () => {
    const api = fakeServer().install();
    api.on('GET', PATH, { status: 200, body: held() });
    await renderScreen(<VerifyChatScreen />);
    await screen.findByText(Q1);

    expect(screen.getByLabelText('Câu trả lời cho trợ lý').props.maxLength).toBe(500);
    await typeAnswer('    ');
    expect(screen.getByRole('button', { name: 'Gửi câu trả lời' })).toBeDisabled();
    expect(api.calls('POST', PATH + '/answers')).toHaveLength(0);
  });

  // a changed question is reloaded, not resent
  it('reloads instead of resending when the turn changed', async () => {
    const api = fakeServer().install();
    api.on('GET', PATH, { status: 200, body: held() }).on('POST', PATH + '/answers', { status: 409, body: { code: 'TURN_CONFLICT' } });
    await renderScreen(<VerifyChatScreen />);
    await screen.findByText(Q1);
    const loads = api.calls('GET', PATH).length;

    await typeAnswer('Tôi tự chuyển');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi câu trả lời' }));

    expect(await screen.findByText('Câu hỏi đã thay đổi. Hãy tải lại trước khi trả lời.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Gửi lại câu trả lời' })).toBeNull();
    await waitFor(() => expect(api.calls('GET', PATH).length).toBeGreaterThan(loads));
  });

  // AC-3
  it('releases with the PIN inside the chat once the assistant allows it', async () => {
    const api = fakeServer().install();
    const closed = held({ intervention: { status: 'CLOSED', mode: 'AI', recommendation: 'RELEASE_OK', canRelease: true,
      turns: [{ seq: 1, question: Q1, answer: 'Không có ai' }, { seq: 2, question: Q2, answer: 'Không' }] } });
    api.on('GET', PATH, { status: 200, body: closed })
      .on('POST', PATH + '/release', { status: 200, body: held({ status: 'RELEASED', version: 4, hold: undefined, intervention: undefined }) });
    await renderScreen(<VerifyChatScreen />);

    expect(await screen.findByText(/Trợ lý chưa thấy dấu hiệu bất thường/)).toBeTruthy();
    expect(screen.queryByLabelText('Câu trả lời cho trợ lý')).toBeNull();
    await fireEvent.press(screen.getByRole('button', { name: 'Xác nhận bằng PIN' }));
    await fireEvent.changeText(screen.getByLabelText('Nhập mã PIN để xác nhận'), '135792');

    expect(await screen.findByText('Đã chuyển tiền thành công')).toBeTruthy();
    expect(api.calls('POST', PATH + '/release').map((call) => call.body)).toEqual([{ expectedVersion: 3, pin: '135792' }]);
    await fireEvent.press(screen.getByRole('button', { name: 'Xem biên lai' }));
    expect(Router.router.replace).toHaveBeenCalledWith({ pathname: '/transfers/[id]', params: { id: ID } });
  });

  // AC-3: the assistant suggests cancelling, so there is no release
  it('warns and offers no release when the assistant suggests cancelling', async () => {
    fakeServer().install().on('GET', PATH, { status: 200, body: held({
      intervention: { status: 'CLOSED', mode: 'AI', recommendation: 'CANCEL_SUGGESTED', canRelease: false, turns: [] } }) });
    await renderScreen(<VerifyChatScreen />);

    expect(await screen.findByText(/có dấu hiệu bạn đang bị hướng dẫn chuyển tiền/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Xác nhận bằng PIN' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Huỷ lệnh' })).toBeTruthy();
  });

  // AC-4
  it('cancels after the user confirms and says no money moved', async () => {
    jest.spyOn(Alert, 'alert').mockImplementation((_t, _m, buttons?: AlertButton[]) => {
      buttons?.find((button) => button.style === 'destructive')?.onPress?.();
    });
    const api = fakeServer().install();
    api.on('GET', PATH, { status: 200, body: held() })
      .on('POST', PATH + '/cancel', { status: 200, body: held({ status: 'CANCELLED', version: 4, intervention: undefined }) });
    await renderScreen(<VerifyChatScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Huỷ lệnh' }));

    expect(await screen.findByText('Đã huỷ lệnh chuyển')).toBeTruthy();
    expect(screen.getByText('Tiền không bị trừ khỏi ví của bạn.')).toBeTruthy();
    expect(api.calls('POST', PATH + '/cancel')[0].body).toEqual({ expectedVersion: 3 });
    expect(screen.queryByLabelText('Câu trả lời cho trợ lý')).toBeNull();
  });

  // EC-1
  it('stops the chat once the hold has expired', async () => {
    fakeServer().install().on('GET', PATH, { status: 200, body: held({
      hold: { reason: 'SESSION_RISK', mode: 'AI', firstQuestion: Q1, expiresAt: '2026-01-01T00:00:00Z' } }) });
    await renderScreen(<VerifyChatScreen />);

    expect(await screen.findByText('Hết hạn xác minh')).toBeTruthy();
    expect(screen.queryByLabelText('Câu trả lời cho trợ lý')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Huỷ lệnh' })).toBeNull();
  });

  it('refuses a malformed id without calling the server', async () => {
    params.id = '../admin';
    const api = fakeServer().install();
    await renderScreen(<VerifyChatScreen />);
    expect(screen.getByText('Mã giao dịch không hợp lệ.')).toBeTruthy();
    expect(api.requests).toHaveLength(0);
  });
});

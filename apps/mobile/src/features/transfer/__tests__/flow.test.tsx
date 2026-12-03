import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import * as SecureStore from 'expo-secure-store';

import type { Transfer } from '@/api/transferTypes';
import { advanceSession } from '@/session/epoch';
import { clearLocal } from '@/session/session';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { SafetySignalsContext } from '@/features/safety/SafetySignals';
import { useTransferDraft } from '../draft';
import { clearFlow } from '../flow';
import { TransferAmountScreen } from '../TransferAmountScreen';
import { TransferReviewScreen } from '../TransferReviewScreen';

const secure = (SecureStore as unknown as { __store: Map<string, string> }).__store;
const params = (Router as unknown as { __params: Record<string, string> }).__params;
const lan = { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null, self: false };
const signals = { msFromOpenToConfirm: 9000, accountPasted: false, backgroundCount: 0, confirmAttempts: 1 };
const held: Transfer = {
  id: '3f1c2a4e-8b7d-4c3a-9e2f-1a2b3c4d5e6f',
  direction: 'OUT',
  status: 'RELEASED',
  amountMinor: 200_000,
  note: 'tiền nhà',
  version: 1,
  createdAt: '2026-11-28T03:00:00Z',
  counterparty: { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null },
};

/** The sixth digit sends the transfer by itself (no call active), like MoMo. */
const enterPin = async (pin: string) => fireEvent.changeText(screen.getByLabelText('Nhập mã PIN để xác nhận'), pin);
const confirm = async () => undefined;
/** The confirm screen's "Chuyển tiền" opens the PIN popup on the same screen. */
const openSheet = async () => {
  fireEvent.press(await screen.findByRole('button', { name: 'Chuyển tiền' }));
  // P28a: the precheck runs first; the sheet opens when it answers.
  await screen.findByLabelText('Nhập mã PIN để xác nhận');
};

function server() {
  return fakeServer()
    .install()
    .on('POST', '/v1/sessions', { status: 201, body: { sessionId: 's-1', expiresAt: new Date(Date.now() + 600_000).toISOString() } })
    .on('POST', '/v1/sessions/s-1/signals', { status: 202, body: { accepted: true, risk: { level: 'LOW', interrupt: false } } })
    // P28a: the platform finds nothing that would hold, so the PIN sheet opens directly.
    .on('POST', '/v1/transfers/precheck', { status: 200, body: { pause: false, reasons: [], question: null } });
}

const readyDraft = () =>
  useTransferDraft.getState().set({ owner: 'u-1', recipient: lan as never, amount: '200000', note: 'tiền nhà', signals, intent: null });

beforeEach(() => {
  secure.clear();
  jest.restoreAllMocks();
  for (const key of Object.keys(params)) delete params[key];
  (Router.router.push as jest.Mock).mockClear();
  (Router.router.replace as jest.Mock).mockClear();
  clearFlow();
  useTransferDraft.getState().clear();
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('amount and review', () => {
  // AC-3
  it('loads the recipient, bounds the amount and moves to review with the behaviour snapshot', async () => {
    params.account = '9876543210';
    server().on('GET', '/v1/accounts/lookup', { status: 200, body: lan });
    await renderScreen(<TransferAmountScreen />);

    expect(await screen.findByText('@lan.anh')).toBeTruthy();
    await fireEvent.changeText(screen.getByLabelText('Số tiền (đ)'), '500');
    expect(screen.getByRole('button', { name: 'Tiếp tục' })).toBeDisabled();
    await fireEvent.changeText(screen.getByLabelText('Số tiền (đ)'), '200.000');
    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục' }));

    await waitFor(() => expect(Router.router.push).toHaveBeenCalledWith('/transfer/review'));
    expect(useTransferDraft.getState()).toMatchObject({ owner: 'u-1', amount: '200000', sessionId: 's-1' });
    expect(useTransferDraft.getState().signals).toMatchObject({ confirmAttempts: 1, accountPasted: false });
  });

  // AC-3 (MoMo-style amount card)
  it('fills the amount and the note from the quick chips and shows the recipient', async () => {
    params.account = '9876543210';
    server().on('GET', '/v1/accounts/lookup', { status: 200, body: lan });
    await renderScreen(<TransferAmountScreen />);

    expect(await screen.findByText('9876 543 210')).toBeTruthy();
    expect(screen.getByText('Secure Shark kiểm tra an toàn trước khi tiền được chuyển')).toBeTruthy();
    // Trimmed like MoMo: no balance line, no paste or call-setup buttons on this screen.
    expect(screen.queryByText(/Số dư ví/)).toBeNull();
    expect(screen.queryByRole('button', { name: 'Dán số tài khoản khác' })).toBeNull();
    await fireEvent.press(screen.getByRole('button', { name: '200.000' }));
    expect(screen.getByLabelText('Số tiền (đ)').props.value).toBe('200.000');
    await fireEvent.press(screen.getByRole('button', { name: 'Cảm ơn nha' }));
    expect(screen.getByLabelText('Nội dung chuyển khoản').props.value).toBe('Cảm ơn nha');
    expect(screen.getByRole('button', { name: 'Cảm ơn nha' }).props.accessibilityState).toMatchObject({ selected: true });
    expect(useTransferDraft.getState()).toMatchObject({ amount: '200000', note: 'Cảm ơn nha' });
  });

  // AC-3
  it('refuses a transfer to yourself', async () => {
    params.account = '1234567890';
    server().on('GET', '/v1/accounts/lookup', { status: 200, body: { ...lan, accountNumber: '1234567890', self: true } });
    await renderScreen(<TransferAmountScreen />);
    expect(await screen.findByText('Không thể chuyển tiền cho chính bạn.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Tiếp tục' })).toBeDisabled();
  });

  // AC-3 / AC-4
  it('shows the recap, and warns when an earlier send is still unresolved', async () => {
    server();
    readyDraft();
    await renderScreen(<TransferReviewScreen />);
    // MoMo-style rows: amount, free fee, source, note, then the total.
    expect(await screen.findAllByText('200.000 ₫')).toHaveLength(2);
    expect(screen.getByText('@lan.anh')).toBeTruthy();
    expect(screen.getByText('Miễn phí')).toBeTruthy();
    expect(screen.getByText('Ví Secure Shark')).toBeTruthy();
    expect(screen.getByText('tiền nhà')).toBeTruthy();
    expect(screen.queryByLabelText('Nhập mã PIN để xác nhận')).toBeNull();
    await openSheet();
    expect(screen.getByLabelText('Nhập mã PIN để xác nhận').props.secureTextEntry).toBe(true);
  });
});

describe('PIN confirmation', () => {
  // AC-4 / EC-1
  it('retries an uncertain send with the same Idempotency-Key and opens the transfer', async () => {
    const api = server();
    let attempt = 0;
    api.on('POST', '/v1/transfers', () => (++attempt === 1 ? 'network-error' : { status: 201, body: held }));
    readyDraft();
    await renderScreen(<TransferReviewScreen />);
    await openSheet();

    await enterPin('135792');
    await confirm();
    expect(await screen.findByText(/Lệnh có thể đã được tiếp nhận/)).toBeTruthy();
    const stored = JSON.parse(secure.get('fd.pending.u-1')!);
    expect(JSON.stringify(stored)).not.toContain('135792');

    await enterPin('135792');
    await confirm();

    await waitFor(() => expect(Router.router.replace).toHaveBeenCalledWith({ pathname: '/transfers/[id]', params: { id: held.id } }));
    const calls = api.calls('POST', '/v1/transfers');
    expect(calls.map((call) => call.idempotencyKey)).toEqual([stored.key, stored.key]);
    expect(calls[1].body).toMatchObject({ recipient: '9876543210', amountMinor: 200_000, note: 'tiền nhà', pin: '135792', sessionId: 's-1' });
    expect(secure.has('fd.pending.u-1')).toBe(false);
    expect(useTransferDraft.getState().intent).toBeNull();
  });

  // P23c AC-5: a held transfer opens its receipt; the verification chat is never opened automatically
  it('opens the receipt, not the verification chat, when the transfer is held', async () => {
    (Router.router.replace as jest.Mock).mockClear();
    const api = server();
    api.on('POST', '/v1/transfers', { status: 201, body: { ...held, status: 'HELD',
      hold: { reason: 'SESSION_RISK', mode: 'AI', firstQuestion: 'Có ai đang gọi điện cho bạn không?', expiresAt: '2099-01-01T00:00:00Z' },
      intervention: { status: 'OPEN', mode: 'AI', turn: { seq: 1, question: 'Có ai đang gọi điện cho bạn không?' }, canRelease: false } } });
    readyDraft();
    await renderScreen(<TransferReviewScreen />);
    await openSheet();
    await enterPin('135792');
    await confirm();

    await waitFor(() => expect(Router.router.replace).toHaveBeenCalledWith({ pathname: '/transfers/[id]', params: { id: held.id } }));
    expect(Router.router.replace).not.toHaveBeenCalledWith(expect.objectContaining({ pathname: '/verify/[id]' }));
    expect(Router.router.push).not.toHaveBeenCalledWith(expect.objectContaining({ pathname: '/verify/[id]' }));
  });

  // P28a AC-5: after "Nói chuyện với trợ lý" on the pause, the PIN opens by itself, the transfer
  // carries the answer and the live call state, and the held transfer opens its verification chat.
  it('sends the pause answer and opens the verification chat the user asked for', async () => {
    (Router.router.replace as jest.Mock).mockClear();
    const api = server();
    api.on('POST', '/v1/transfers', { status: 201, body: { ...held, status: 'HELD' } });
    readyDraft();
    useTransferDraft.getState().set({ pauseAnswer: 'NO', resumePin: true, afterSend: 'verify' });
    const signalsNow = { call: 'active' as const, capture: 'off' as const, sharing: false, callHintShown: true, markCallHint: () => undefined };
    await renderScreen(
      <SafetySignalsContext.Provider value={signalsNow}>
        <TransferReviewScreen />
      </SafetySignalsContext.Provider>,
    );
    await screen.findByLabelText('Nhập mã PIN để xác nhận');
    await enterPin('135792');
    // In a call the sixth digit does not send by itself: the user confirms explicitly.
    await fireEvent.press(screen.getByRole('button', { name: 'Xác nhận chuyển tiền' }));
    await waitFor(() => expect(Router.router.replace).toHaveBeenCalledWith({ pathname: '/verify/[id]', params: { id: held.id } }));
    const [call] = api.calls('POST', '/v1/transfers');
    expect(call.body).toMatchObject({ pauseAnswer: 'NO', signals: { callActive: true, screenCaptured: false } });
    // The answered pause is not asked again: no precheck for this send.
    expect(api.calls('POST', '/v1/transfers/precheck')).toHaveLength(0);
  });

  // P28a EC-8 / AC-6: unknown states are sent as null and no pause answer is added.
  it('sends unknown signals as null and no pause answer for an ordinary transfer', async () => {
    const api = server();
    api.on('POST', '/v1/transfers', { status: 201, body: held });
    readyDraft();
    await renderScreen(<TransferReviewScreen />);
    await openSheet();
    await enterPin('135792');
    await waitFor(() => expect(api.calls('POST', '/v1/transfers')).toHaveLength(1));
    const [call] = api.calls('POST', '/v1/transfers');
    expect(call.body).toMatchObject({ signals: { callActive: null, screenCaptured: null } });
    expect(call.body).not.toHaveProperty('pauseAnswer');
  });

  // EC-1
  it('sends nothing when the recovery copy cannot be stored', async () => {
    const api = server();
    jest.spyOn(SecureStore, 'setItemAsync').mockRejectedValueOnce(new Error('keystore locked'));
    readyDraft();
    await renderScreen(<TransferReviewScreen />);
    await openSheet();

    await enterPin('135792');
    await confirm();

    expect(await screen.findByText('Chưa lưu được thông tin khôi phục. Lệnh chưa được gửi.', {}, { timeout: 4000 })).toBeTruthy();
    expect(screen.queryByText(/Lệnh có thể đã được tiếp nhận/)).toBeNull();
    expect(api.calls('POST', '/v1/transfers')).toHaveLength(0);
  });

  // AC-4
  it('drops the saved intent when the server refuses the transfer outright', async () => {
    server().on('POST', '/v1/transfers', { status: 422, body: { code: 'INSUFFICIENT_BALANCE' } });
    readyDraft();
    await renderScreen(<TransferReviewScreen />);
    await openSheet();

    await enterPin('135792');
    await confirm();

    expect(await screen.findByText('Số dư không đủ để chuyển tiền.', {}, { timeout: 4000 })).toBeTruthy();
    expect(secure.has('fd.pending.u-1')).toBe(false);
    expect(Router.router.replace).not.toHaveBeenCalled();
  });

  // AC-11
  it('ignores a reply that arrives after the account changed', async () => {
    let release: () => void = () => undefined;
    server().on('POST', '/v1/transfers', () => new Promise((resolve) => (release = () => resolve({ status: 201, body: held }))));
    readyDraft();
    await renderScreen(<TransferReviewScreen />);
    await openSheet();

    await enterPin('135792');
    await confirm();
    await waitFor(() => expect(secure.has('fd.pending.u-1')).toBe(true));
    await clearLocal(null);
    release();

    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(Router.router.replace).not.toHaveBeenCalled();
    expect(useTransferDraft.getState().owner).toBeNull();
    advanceSession();
  });
});

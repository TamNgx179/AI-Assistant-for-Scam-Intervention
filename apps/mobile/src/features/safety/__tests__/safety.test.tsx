import { act, fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import { Text } from 'react-native';
import { useState, type ReactElement } from 'react';
import { useTransferDraft } from '@/features/transfer/draft';
import { clearFlow } from '@/features/transfer/flow';
import { TransferAmountScreen } from '@/features/transfer/TransferAmountScreen';
import { TransferReviewScreen } from '@/features/transfer/TransferReviewScreen';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';
import { OtpInput } from '@/ui/OtpInput';
import { PinBoxes } from '@/ui/PinBoxes';
import { PauseCheckScreen } from '../PauseCheckScreen';
import { PAUSE_TITLE } from '../pauseCopy';
import { BANNER_TITLE, SafetyBanner } from '../SafetyBanner';
import { SafetySignalsContext, SafetySignalsProvider, useSafetySignals, type SafetySignals } from '../SafetySignals';
import { MASK_LABEL, SensitiveMask } from '../SensitiveMask';

const params = (Router as unknown as { __params: Record<string, string> }).__params;
const router = Router.router as unknown as Record<'push' | 'replace' | 'back' | 'dismissAll', jest.Mock>;
const lan = { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null, self: false };
const signals = { msFromOpenToConfirm: 9000, accountPasted: false, backgroundCount: 0, confirmAttempts: 1 };

function state(patch: Partial<SafetySignals> = {}): SafetySignals {
  const capture = patch.capture ?? 'off';
  return { call: 'inactive', capture, sharing: capture === 'on', callHintShown: false, markCallHint: jest.fn(), ...patch };
}
/** The signals as a state the test can change later, without replacing the render wrappers. */
let setSignals: (value: SafetySignals) => void = () => undefined;
function Controlled({ initial, children }: { initial: SafetySignals; children: ReactElement }) {
  const [value, setValue] = useState(initial);
  setSignals = setValue;
  return <SafetySignalsContext.Provider value={value}>{children}</SafetySignalsContext.Provider>;
}
const withSignals = (value: SafetySignals, ui: ReactElement) => <Controlled initial={value}>{ui}</Controlled>;
const change = (value: SafetySignals) => act(async () => setSignals(value));
const sharing = () => state({ capture: 'on' });

function server() {
  return fakeServer()
    .install()
    .on('GET', '/v1/features', { status: 200, body: { features: {} } })
    .on('POST', '/v1/sessions', { status: 201, body: { sessionId: 's-1', expiresAt: new Date(Date.now() + 600_000).toISOString() } })
    .on('POST', '/v1/sessions/s-1/signals', { status: 202, body: { accepted: true, risk: { level: 'LOW', interrupt: false } } });
}
const readyDraft = () =>
  useTransferDraft.getState().set({ owner: 'u-1', recipient: lan as never, amount: '200000', note: '', signals, intent: null });

beforeEach(() => {
  jest.useRealTimers();
  for (const mock of Object.values(router)) mock.mockClear();
  for (const key of Object.keys(params)) delete params[key];
  useTransferDraft.getState().clear();
  clearFlow();
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('Mức 1: shared screen', () => {
  // AC-1 / AC-2
  it('shows an alert banner while shared, collapses on "Tôi hiểu", and goes away when sharing stops', async () => {
    server();
    await renderScreen(withSignals(sharing(), <SafetyBanner />));
    expect(screen.getByRole('alert')).toBeTruthy();
    expect(screen.getByText(BANNER_TITLE)).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Hỏi trợ lý' }));
    expect(router.push).toHaveBeenCalledWith('/assistant');
    await fireEvent.press(screen.getByRole('button', { name: 'Tôi hiểu' }));
    expect(screen.queryByText(BANNER_TITLE)).toBeNull();
    expect(screen.getByRole('button', { name: `${BANNER_TITLE}. Mở lại cảnh báo` })).toBeTruthy();
    await change(state());
    expect(screen.queryByRole('alert')).toBeNull();
  });

  // AC-1: balance, QR, PIN and OTP are not rendered while shared
  it('masks sensitive content and removes the PIN and OTP fields', async () => {
    server();
    await renderScreen(
      withSignals(
        sharing(),
        <>
          <SensitiveMask>
            <Text>50.000.000 ₫</Text>
          </SensitiveMask>
          <PinBoxes value="" onChange={() => undefined} label="Nhập mã PIN" />
          <OtpInput value="12" onChange={() => undefined} />
        </>,
      ),
    );
    expect(screen.queryByText('50.000.000 ₫')).toBeNull();
    expect(screen.getAllByLabelText(MASK_LABEL)).toHaveLength(3);
    expect(screen.queryByLabelText('Mã OTP')).toBeNull();
    // AC-2: back without remounting once sharing stops.
    await change(state());
    expect(screen.getByText('50.000.000 ₫')).toBeTruthy();
    expect(screen.queryByLabelText(MASK_LABEL)).toBeNull();
    expect(screen.getByLabelText('Mã OTP')).toBeTruthy();
  });

  // AC-1: the confirm button is locked with its reason and nothing is asked of the server
  it('locks "Chuyển tiền" on the review screen while shared', async () => {
    const api = server();
    readyDraft();
    await renderScreen(withSignals(sharing(), <TransferReviewScreen />));
    const button = await screen.findByRole('button', { name: 'Chuyển tiền' });
    expect(button).toBeDisabled();
    expect(screen.getByText('Tạm khoá chuyển tiền khi màn hình đang được chia sẻ. Hãy dừng chia sẻ để tiếp tục.')).toBeTruthy();
    await fireEvent.press(button);
    expect(api.calls('POST', '/v1/transfers/precheck')).toHaveLength(0);
    // AC-2: unlocked as soon as sharing stops, without reopening the screen.
    await change(state());
    expect(screen.getByRole('button', { name: 'Chuyển tiền' })).not.toBeDisabled();
  });

  // AC-7 / EC-7: Expo Go has no native module, so every signal is unknown and nothing is locked
  it('treats missing native modules as unknown', async () => {
    server();
    function Probe() {
      const s = useSafetySignals();
      return <Text>{`${s.call}/${s.capture}/${s.sharing}`}</Text>;
    }
    await renderScreen(
      <SafetySignalsProvider>
        <Probe />
      </SafetySignalsProvider>,
    );
    expect(await screen.findByText('unknown/unknown/false')).toBeTruthy();
  });
});

describe('Mức 3: "Khoan đã" before the PIN', () => {
  // AC-3: the platform would hold, so the pause opens instead of the PIN sheet
  it('asks the platform first and opens the pause with its reasons', async () => {
    const api = server().on('POST', '/v1/transfers/precheck', {
      status: 200,
      body: { pause: true, reasons: ['CALL_ACTIVE', 'NEW_RECIPIENT'], question: { id: 'CALL_GUIDANCE', text: 'Có ai đang trên điện thoại hướng dẫn bạn chuyển khoản này không?' } },
    });
    readyDraft();
    await renderScreen(withSignals(state({ call: 'active' }), <TransferReviewScreen />));
    await fireEvent.press(await screen.findByRole('button', { name: 'Chuyển tiền' }));
    await waitFor(() => expect(router.push).toHaveBeenCalledWith('/transfer/pause'));
    expect(screen.queryByLabelText('Nhập mã PIN để xác nhận')).toBeNull();
    const [call] = api.calls('POST', '/v1/transfers/precheck');
    expect(call.body).toMatchObject({ recipient: '9876543210', amountMinor: 200_000, signals: { callActive: true, screenCaptured: false } });
    expect(useTransferDraft.getState().pause?.reasons).toEqual(['CALL_ACTIVE', 'NEW_RECIPIENT']);
  });

  // EC-4: the check failed, so the PIN sheet does not open and the user can try again
  it('never skips the pause when the check fails', async () => {
    server().on('POST', '/v1/transfers/precheck', 'network-error');
    readyDraft();
    await renderScreen(withSignals(state(), <TransferReviewScreen />));
    await fireEvent.press(await screen.findByRole('button', { name: 'Chuyển tiền' }));
    expect(await screen.findByText(/kết nối|mạng/i)).toBeTruthy();
    expect(screen.queryByLabelText('Nhập mã PIN để xác nhận')).toBeNull();
    expect(router.push).not.toHaveBeenCalledWith('/transfer/pause');
  });

  const pauseDraft = () => {
    readyDraft();
    useTransferDraft.getState().set({
      pause: { reasons: ['CALL_ACTIVE', 'NEW_RECIPIENT'], question: { id: 'CALL_GUIDANCE', text: 'Có ai đang trên điện thoại hướng dẫn bạn chuyển khoản này không?' } },
    });
  };

  // AC-3 / EC-2: reason, question and a 15 s lock that a call ending does not reset
  it('shows the reasons and the question, and unlocks "Vẫn chuyển" after 15 seconds', async () => {
    jest.useFakeTimers();
    server();
    pauseDraft();
    await renderScreen(withSignals(state({ call: 'active' }), <PauseCheckScreen />));
    expect(screen.getByText(PAUSE_TITLE)).toBeTruthy();
    expect(screen.getByText('• Bạn đang trong cuộc gọi.')).toBeTruthy();
    expect(screen.getByText('Có ai đang trên điện thoại hướng dẫn bạn chuyển khoản này không?')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Vẫn chuyển (15 giây)' })).toBeDisabled();
    await act(async () => {jest.advanceTimersByTime(8_000);});
    await change(state({ call: 'inactive' }));
    expect(screen.getByText('• Bạn đang trong cuộc gọi.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Vẫn chuyển (7 giây)' })).toBeDisabled();
    await act(async () => {jest.advanceTimersByTime(7_500);});
    const go = screen.getByRole('button', { name: 'Vẫn chuyển' });
    expect(go).not.toBeDisabled();
    await fireEvent.press(go);
    expect(useTransferDraft.getState()).toMatchObject({ pauseAnswer: 'SKIPPED', resumePin: true, afterSend: 'receipt' });
    expect(router.back).toHaveBeenCalled();
  });

  // AC-4: "Có" shows what to do and makes cancelling the main action; cancelling sends nothing
  it('after "Có" cancels without creating anything', async () => {
    const api = server();
    pauseDraft();
    await renderScreen(withSignals(state({ call: 'active' }), <PauseCheckScreen />));
    await fireEvent.press(screen.getByRole('button', { name: 'Có' }));
    expect(screen.getByText('Hãy cúp máy ngay. Công an, ngân hàng không bao giờ yêu cầu bạn chuyển tiền qua điện thoại.')).toBeTruthy();
    const buttons = screen.getAllByRole('button').map((b) => b.props.accessibilityLabel);
    expect(buttons.indexOf('Huỷ lệnh')).toBeLessThan(buttons.indexOf('Nói chuyện với trợ lý'));
    await fireEvent.press(screen.getByRole('button', { name: 'Huỷ lệnh' }));
    expect(router.dismissAll).toHaveBeenCalled();
    expect(useTransferDraft.getState().recipient).toBeNull();
    expect(api.calls('POST', '/v1/transfers')).toHaveLength(0);
  });

  it('goes to the PIN and then the verification chat when the user asks for the assistant', async () => {
    server();
    pauseDraft();
    await renderScreen(withSignals(state(), <PauseCheckScreen />));
    await fireEvent.press(screen.getByRole('button', { name: 'Không' }));
    await fireEvent.press(screen.getByRole('button', { name: 'Nói chuyện với trợ lý' }));
    expect(useTransferDraft.getState()).toMatchObject({ pauseAnswer: 'NO', resumePin: true, afterSend: 'verify' });
  });

  // EC-3: sharing keeps "Vẫn chuyển" locked even after the 15 s
  it('keeps "Vẫn chuyển" locked while the screen is shared', async () => {
    jest.useFakeTimers();
    server();
    pauseDraft();
    await renderScreen(withSignals(sharing(), <PauseCheckScreen />));
    await act(async () => {jest.advanceTimersByTime(16_000);});
    expect(screen.getByRole('button', { name: 'Vẫn chuyển' })).toBeDisabled();
    expect(screen.getByText('Tạm khoá chuyển tiền khi màn hình đang được chia sẻ. Hãy dừng chia sẻ để tiếp tục.')).toBeTruthy();
  });
});

describe('Mức 2: in-call hint', () => {
  const HINT = 'Bạn đang trong cuộc gọi. Nếu ai đó đang hướng dẫn bạn chuyển tiền, hãy dừng lại.';
  // AC-9: once per app session
  it('shows the hint on the first amount screen in a call and not after that', async () => {
    params.account = '9876543210';
    server().on('GET', '/v1/accounts/lookup', { status: 200, body: lan });
    const first = state({ call: 'active' });
    const view = await renderScreen(withSignals(first, <TransferAmountScreen />));
    expect(await screen.findByText(HINT)).toBeTruthy();
    expect(first.markCallHint).toHaveBeenCalled();
    await view.unmount();
    await renderScreen(withSignals(state({ call: 'active', callHintShown: true }), <TransferAmountScreen />));
    expect(await screen.findByText('@lan.anh')).toBeTruthy();
    expect(screen.queryByText(HINT)).toBeNull();
  });

  // EC-1: unknown call state (permission refused) shows nothing
  it('shows nothing when the call state is unknown', async () => {
    params.account = '9876543210';
    server().on('GET', '/v1/accounts/lookup', { status: 200, body: lan });
    await renderScreen(withSignals(state({ call: 'unknown' }), <TransferAmountScreen />));
    expect(await screen.findByText('@lan.anh')).toBeTruthy();
    expect(screen.queryByText(HINT)).toBeNull();
  });
});

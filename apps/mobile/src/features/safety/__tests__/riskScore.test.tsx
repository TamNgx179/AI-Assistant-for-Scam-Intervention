import { act, fireEvent, screen, waitFor } from '@testing-library/react-native';
import { Alert, type AlertButton } from 'react-native';
import * as Router from 'expo-router';
import { useState, type ReactElement } from 'react';
import { useTransferDraft } from '@/features/transfer/draft';
import { clearFlow } from '@/features/transfer/flow';
import { TransferReviewScreen } from '@/features/transfer/TransferReviewScreen';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';
import { LOCAL_GREETING, PrecheckAssistantScreen } from '../PrecheckAssistantScreen';
import { CANCELLED_TOAST, REASON_SHORT, VERDICT_COPY, WARNING_SAFE, WARNING_TITLE } from '../pauseCopy';
import { RiskWarningScreen } from '../RiskWarningScreen';
import { SafetySignalsContext, signalValues, type SafetySignals } from '../SafetySignals';

/** P29, docs/spec.md rules 71-79: warning, assistant chat before the PIN, and the new signals. */
const router = Router.router as unknown as Record<'push' | 'replace' | 'back' | 'dismissAll', jest.Mock>;
const lan = { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null, self: false };
const signals = { msFromOpenToConfirm: 9000, accountPasted: false, backgroundCount: 0, confirmAttempts: 1 };
const PRECHECK = '5b0c6a4e-1f7d-4a51-9f39-2f4f7c1d9a10';

function state(patch: Partial<SafetySignals> = {}): SafetySignals {
  return { call: 'inactive', capture: 'off', sharing: false, callHintShown: false, markCallHint: jest.fn(), ...patch };
}
function Controlled({ initial, children }: { initial: SafetySignals; children: ReactElement }) {
  const [value] = useState(initial);
  return <SafetySignalsContext.Provider value={value}>{children}</SafetySignalsContext.Provider>;
}
const withSignals = (value: SafetySignals, ui: ReactElement) => <Controlled initial={value}>{ui}</Controlled>;

function server() {
  return fakeServer()
    .install()
    .on('GET', '/v1/features', { status: 200, body: { features: {} } })
    .on('POST', '/v1/sessions', { status: 201, body: { sessionId: 's-1', expiresAt: new Date(Date.now() + 600_000).toISOString() } })
    .on('POST', '/v1/sessions/s-1/signals', { status: 202, body: { accepted: true, risk: { level: 'LOW', interrupt: false } } });
}
const readyDraft = () =>
  useTransferDraft.getState().set({ owner: 'u-1', recipient: lan as never, amount: '200000', note: '', signals, intent: null });
const riskDraft = () => {
  readyDraft();
  useTransferDraft.getState().set({
    risk: { level: 'WARN', topReasons: ['CALL_ACTIVE', 'NEW_RECIPIENT'], precheckId: PRECHECK, recipient: lan.accountNumber, amountMinor: 200_000 },
  });
};
const chatUrl = `/v1/transfers/precheck/${PRECHECK}/assistant`;

beforeEach(() => {
  jest.useRealTimers();
  for (const mock of Object.values(router)) mock.mockClear();
  useTransferDraft.getState().clear();
  clearFlow();
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('P29 review: the score decides what comes before the PIN', () => {
  it('opens the warning for WARN and sends the new score signals', async () => {
    const api = server().on('POST', '/v1/transfers/precheck', {
      status: 200,
      body: { pause: true, reasons: ['CALL_ACTIVE', 'NEW_RECIPIENT'], question: null, level: 'WARN', score: 0.43,
        topReasons: ['CALL_ACTIVE', 'NEW_RECIPIENT'], precheckId: PRECHECK },
    });
    readyDraft();
    useTransferDraft.getState().set({ amountEdits: 3, reviewVisits: 2 });
    await renderScreen(withSignals(state({ call: 'active', sharedEarlier: true, sensitiveInCall: true }), <TransferReviewScreen />));
    await fireEvent.press(await screen.findByRole('button', { name: 'Chuyển tiền' }));
    await waitFor(() => expect(router.push).toHaveBeenCalledWith('/transfer/warning'));
    expect(router.push).not.toHaveBeenCalledWith('/transfer/pause');
    expect(screen.queryByLabelText('Nhập mã PIN để xác nhận')).toBeNull();
    const [call] = api.calls('POST', '/v1/transfers/precheck');
    expect(call.body).toMatchObject({
      signals: { callActive: true, screenCaptured: false, amountEdits: 3, backtracks: 1, screenSharedEarlier: true, sensitiveInCall: true },
    });
    expect(typeof (call.body as { signals: { confirmDwellMs: number } }).signals.confirmDwellMs).toBe('number');
    expect(useTransferDraft.getState().risk).toMatchObject({ level: 'WARN', precheckId: PRECHECK, amountMinor: 200_000 });
  });

  it('goes straight to the PIN for NONE, and after the chat sends the precheck id', async () => {
    const api = server()
      .on('POST', '/v1/transfers/precheck', { status: 200, body: { pause: false, reasons: [], question: null, level: 'NONE', score: 0.1, topReasons: [] } })
      .on('POST', '/v1/transfers', { status: 201, body: { id: 't-1', direction: 'OUT', status: 'RELEASED', amountMinor: 200_000, version: 1,
        createdAt: new Date().toISOString(), counterparty: { accountNumber: lan.accountNumber, username: 'lan.anh', avatarUrl: null } } });
    riskDraft();
    useTransferDraft.getState().set({ precheckId: PRECHECK, scoreSignals: { amountEdits: 0, backtracks: 0, confirmDwellMs: 5000 } });
    await renderScreen(withSignals(state(), <TransferReviewScreen />));
    // The chat already answered for this recipient and amount: no new precheck.
    await fireEvent.press(await screen.findByRole('button', { name: 'Chuyển tiền' }));
    expect(api.calls('POST', '/v1/transfers/precheck')).toHaveLength(0);
    expect(await screen.findByLabelText('Nhập mã PIN để xác nhận')).toBeTruthy();
  });

  it('signalValues: unknown stays null, a seen event is true', () => {
    expect(signalValues(state({ call: 'unknown', capture: 'unknown' }))).toMatchObject({ screenSharedEarlier: null, sensitiveInCall: null });
    expect(signalValues(state())).toMatchObject({ screenSharedEarlier: false, sensitiveInCall: false });
    expect(signalValues(state({ capture: 'unknown', sharedEarlier: true, sensitiveInCall: true }))).toMatchObject({
      screenSharedEarlier: true, sensitiveInCall: true,
    });
  });
});

describe('P29 warning screen', () => {
  it('is calm: title, at most two reasons as plain words, the summary, and only "Kiểm tra cùng trợ lý" or "Huỷ lệnh"', async () => {
    const api = server();
    riskDraft();
    await renderScreen(withSignals(state(), <RiskWarningScreen />));
    expect(screen.getByText(WARNING_TITLE)).toBeTruthy();
    expect(screen.getByText(REASON_SHORT.CALL_ACTIVE)).toBeTruthy();
    expect(screen.getByText(REASON_SHORT.NEW_RECIPIENT)).toBeTruthy();
    expect(screen.queryByText('CALL_ACTIVE')).toBeNull();
    expect(screen.getByText(WARNING_SAFE)).toBeTruthy();
    expect(screen.getByText('@lan.anh')).toBeTruthy();
    expect(screen.getByText('•••• 210')).toBeTruthy();
    expect(screen.queryByRole('button', { name: /Vẫn chuyển/ })).toBeNull();
    await fireEvent.press(screen.getByRole('button', { name: 'Kiểm tra cùng trợ lý' }));
    expect(router.replace).toHaveBeenCalledWith('/transfer/assistant');
    await fireEvent.press(screen.getByRole('button', { name: 'Huỷ lệnh' }));
    expect(router.dismissAll).toHaveBeenCalled();
    expect(useTransferDraft.getState().recipient).toBeNull();
    expect(api.calls('POST', '/v1/transfers')).toHaveLength(0);
    expect(CANCELLED_TOAST).toContain('Không có tiền nào được chuyển');
  });
});

/** A scripted check: three questions, "Có" to the first one is a red flag on the server. */
function checkServer(verdictFor: (answers: string[]) => 'RED_FLAG' | 'UNSURE' | 'OK') {
  const answers: string[] = [];
  return server().on('POST', chatUrl, (request) => {
    const body = (request.body ?? {}) as { choice?: string; message?: string };
    const given = body.choice ?? (body.message ? 'TEXT:' + body.message : undefined);
    if (!given) {
      return { status: 200, body: { answer: 'Mình thấy bạn đang trong cuộc gọi. Mình hỏi nhanh 3 câu nhé.',
        question: { id: 'Q1', text: 'Người đang gọi có bảo bạn chuyển khoản này không?', number: 1, total: 3 },
        verdict: null, answered: 0, source: 'PRESET', fallback: false } };
    }
    answers.push(given);
    if (answers.length < 3) {
      const n = answers.length + 1;
      return { status: 200, body: { answer: 'Cảm ơn bạn.', question: { id: 'Q' + n, text: 'Câu hỏi số ' + n + '?', number: n, total: 3 },
        verdict: null, answered: answers.length, source: 'LLM', fallback: false } };
    }
    return { status: 200, body: { answer: '', question: null, verdict: verdictFor(answers), answered: 3, source: 'PRESET', fallback: false } };
  });
}

describe('P29 addendum: the assistant asks before the PIN', () => {
  it('asks 3 questions one at a time with progress; a red flag shows the red card, cancel creates nothing', async () => {
    jest.useFakeTimers();
    const api = checkServer((answers) => (answers[0] === 'YES' ? 'RED_FLAG' : 'OK'));
    riskDraft();
    await renderScreen(withSignals(state(), <PrecheckAssistantScreen />));
    expect(await screen.findByText('Người đang gọi có bảo bạn chuyển khoản này không?')).toBeTruthy();
    expect(screen.getByText('Câu 1/3')).toBeTruthy();
    expect(screen.queryByRole('button', { name: /Công an, ngân hàng/ })).toBeNull();
    await fireEvent.press(screen.getByRole('button', { name: 'Có' }));
    expect(await screen.findByText('Câu hỏi số 2?')).toBeTruthy();
    expect(screen.getByText('Câu 2/3')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Không' }));
    expect(await screen.findByText('Câu hỏi số 3?')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Tôi không chắc' }));
    expect(await screen.findByText(VERDICT_COPY.RED_FLAG.title)).toBeTruthy();
    expect(screen.getByText('Lệnh sẽ được tạm giữ để kiểm tra.')).toBeTruthy();
    expect(api.calls('POST', chatUrl).map((c) => (c.body as { choice?: string }).choice)).toEqual([undefined, 'YES', 'NO', 'UNSURE']);
    expect(screen.queryByRole('button', { name: 'Có' })).toBeNull();
    const go = screen.getByRole('button', { name: 'Vẫn chuyển' });
    expect(go).toBeDisabled();
    await act(async () => { jest.advanceTimersByTime(15_500); });
    expect(screen.getByRole('button', { name: 'Vẫn chuyển' })).not.toBeDisabled();
    await fireEvent.press(screen.getByRole('button', { name: 'Huỷ lệnh' }));
    expect(router.dismissAll).toHaveBeenCalled();
    expect(api.calls('POST', '/v1/transfers')).toHaveLength(0);
  });

  it('all "Không": the green card, "Tiếp tục chuyển" unlocks after 5 s and brings the PIN back with the precheck id', async () => {
    jest.useFakeTimers();
    checkServer(() => 'OK');
    riskDraft();
    await renderScreen(withSignals(state(), <PrecheckAssistantScreen />));
    await screen.findByText('Người đang gọi có bảo bạn chuyển khoản này không?');
    for (const question of ['Câu hỏi số 2?', 'Câu hỏi số 3?']) {
      await fireEvent.press(screen.getByRole('button', { name: 'Không' }));
      await screen.findByText(question);
    }
    await fireEvent.press(screen.getByRole('button', { name: 'Không' }));
    expect(await screen.findByText(VERDICT_COPY.OK.title)).toBeTruthy();
    expect(screen.queryByText('Lệnh sẽ được tạm giữ để kiểm tra.')).toBeNull();
    expect(screen.getByRole('button', { name: 'Tiếp tục chuyển' })).toBeDisabled();
    await act(async () => { jest.advanceTimersByTime(5_500); });
    await fireEvent.press(screen.getByRole('button', { name: 'Tiếp tục chuyển' }));
    expect(useTransferDraft.getState()).toMatchObject({ precheckId: PRECHECK, resumePin: true, afterSend: 'receipt' });
    expect(router.back).toHaveBeenCalled();
  });

  it('an unsure answer gives the amber card with "Huỷ lệnh" and "Vẫn chuyển" side by side', async () => {
    checkServer(() => 'UNSURE');
    riskDraft();
    await renderScreen(withSignals(state(), <PrecheckAssistantScreen />));
    await screen.findByText('Người đang gọi có bảo bạn chuyển khoản này không?');
    for (let i = 0; i < 3; i += 1) {
      await fireEvent.press(screen.getByRole('button', { name: 'Tôi không chắc' }));
      await waitFor(() => expect(screen.queryByLabelText('Trợ lý đang trả lời')).toBeNull());
    }
    expect(await screen.findByText(VERDICT_COPY.UNSURE.title)).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Huỷ lệnh' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Vẫn chuyển' })).toBeDisabled();
  });

  it('"Trả lời khác…" sends the user\'s own words', async () => {
    const api = checkServer(() => 'RED_FLAG');
    riskDraft();
    await renderScreen(withSignals(state(), <PrecheckAssistantScreen />));
    await screen.findByText('Người đang gọi có bảo bạn chuyển khoản này không?');
    await fireEvent.press(screen.getByRole('button', { name: 'Trả lời khác' }));
    await fireEvent.changeText(screen.getByLabelText('Câu trả lời khác'), 'ừ họ bảo chuyển gấp');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi câu trả lời' }));
    expect(await screen.findByText('Câu hỏi số 2?')).toBeTruthy();
    expect(screen.getByText('ừ họ bảo chuyển gấp')).toBeTruthy();
    expect(api.calls('POST', chatUrl)[1].body).toEqual({ message: 'ừ họ bảo chuyển gấp' });
  });

  it('closing asks first and then cancels; an unreachable platform still greets and lets the user cancel', async () => {
    jest.spyOn(Alert, 'alert').mockImplementation((_t, _m, buttons?: AlertButton[]) => {
      buttons?.find((b) => b.text === 'Huỷ lệnh')?.onPress?.();
    });
    const api = server().on('POST', chatUrl, 'network-error');
    riskDraft();
    await renderScreen(withSignals(state(), <PrecheckAssistantScreen />));
    expect(await screen.findByText(LOCAL_GREETING)).toBeTruthy();
    expect(screen.getByText(/kết nối|mạng/i)).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Đóng' }));
    expect(Alert.alert).toHaveBeenCalledWith('Huỷ kiểm tra và huỷ lệnh?', expect.any(String), expect.any(Array));
    expect(router.dismissAll).toHaveBeenCalled();
    expect(api.calls('POST', '/v1/transfers')).toHaveLength(0);
  });
});

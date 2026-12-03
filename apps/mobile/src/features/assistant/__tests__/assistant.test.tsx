import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import { Alert, type AlertButton } from 'react-native';

import type { AssistantMessage } from '@/api/assistantTypes';
import { ChatListScreen } from '@/features/chat/ChatListScreen';
import { HomeScreen } from '@/features/wallet/HomeScreen';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { AssistantScreen } from '../AssistantScreen';

const PATH = '/v1/assistant/messages';

const msg = (seq: number, role: 'USER' | 'ASSISTANT', text: string, overrides: Partial<AssistantMessage> = {}): AssistantMessage => ({
  id: 'a-' + seq,
  seq,
  role,
  text,
  fallback: false,
  suggestions: [],
  clientMessageId: role === 'USER' ? 'c-' + seq : null,
  createdAt: `2026-11-30T03:0${seq}:00Z`,
  ...overrides,
});

function server(items: AssistantMessage[] = [], features: Record<string, boolean> = {}) {
  return fakeServer()
    .install()
    .on('GET', '/v1/features', { status: 200, body: { features } })
    .on('GET', PATH, { status: 200, body: { items, hasOlder: false } });
}

/** Answers a question after {@code release()} is called, echoing its client id. */
function deferredAnswer(answer: Partial<AssistantMessage> = {}) {
  let release: () => void = () => undefined;
  const gate = new Promise<void>((resolve) => { release = resolve; });
  return {
    release: () => release(),
    handler: async (request: { body: unknown }) => {
      await gate;
      const body = request.body as { clientMessageId: string; text: string };
      return {
        status: 201,
        body: {
          question: msg(5, 'USER', body.text, { clientMessageId: body.clientMessageId }),
          answer: msg(6, 'ASSISTANT', 'Đừng đọc mã OTP cho ai.', { suggestions: ['Lỡ đưa OTP rồi thì sao?'], ...answer }),
        },
      };
    },
  };
}

beforeEach(() => {
  jest.restoreAllMocks();
  (Router.router.push as jest.Mock).mockClear();
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('assistant screen', () => {
  // AC-8: the question shows at once, a typing indicator until the answer, then follow-up suggestions
  it('shows the question at once, a typing indicator, then the answer with tappable suggestions', async () => {
    const answer = deferredAnswer();
    const api = server().on('POST', PATH, answer.handler);
    await renderScreen(<AssistantScreen />);

    expect(await screen.findByText('Trợ lý an toàn Secure Shark')).toBeTruthy();
    expect(screen.getByText(/Đừng gửi mã OTP, mật khẩu hay mã PIN/)).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Công an, ngân hàng có bao giờ yêu cầu chuyển tiền qua điện thoại không?' }));

    expect(await screen.findByText('Công an, ngân hàng có bao giờ yêu cầu chuyển tiền qua điện thoại không?')).toBeTruthy();
    expect(screen.getByLabelText('Trợ lý đang trả lời')).toBeTruthy();
    answer.release();

    expect(await screen.findByText('Đừng đọc mã OTP cho ai.')).toBeTruthy();
    expect(screen.queryByLabelText('Trợ lý đang trả lời')).toBeNull();
    const first = api.calls('POST', PATH)[0].body as { clientMessageId: string; text: string };
    expect(first.text).toBe('Công an, ngân hàng có bao giờ yêu cầu chuyển tiền qua điện thoại không?');
    expect(first.clientMessageId).toMatch(/^[0-9a-f-]{36}$/);
    // The starting questions are gone once there is history; the latest answer's suggestions remain.
    expect(screen.queryByRole('button', { name: 'Người gọi bảo giữ bí mật, không được cúp máy thì sao?' })).toBeNull();

    const followUp = deferredAnswer();
    api.on('POST', PATH, followUp.handler);
    await fireEvent.press(screen.getByRole('button', { name: 'Lỡ đưa OTP rồi thì sao?' }));
    followUp.release();
    await waitFor(() => expect(api.calls('POST', PATH)).toHaveLength(2));
    expect((api.calls('POST', PATH)[1].body as { text: string }).text).toBe('Lỡ đưa OTP rồi thì sao?');
  });

  it('sends a typed question trimmed', async () => {
    const answer = deferredAnswer();
    const api = server().on('POST', PATH, answer.handler);
    answer.release();
    await renderScreen(<AssistantScreen />);
    await screen.findByText('Trợ lý an toàn Secure Shark');
    await fireEvent.changeText(screen.getByLabelText('Câu hỏi cho trợ lý'), '  Có người gọi xưng công an  ');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi' }));
    await waitFor(() => expect(api.calls('POST', PATH)[0]?.body).toMatchObject({ text: 'Có người gọi xưng công an' }));
  });

  // AC-8 / EC-5: a failed question stays with a retry that reuses the client id
  it('keeps a failed question and retries it with the same client id', async () => {
    let attempt = 0;
    const api = server().on('POST', PATH, (request) => {
      attempt += 1;
      if (attempt === 1) return 'network-error';
      const body = request.body as { clientMessageId: string; text: string };
      return { status: 201, body: { question: msg(1, 'USER', body.text, { clientMessageId: body.clientMessageId }), answer: msg(2, 'ASSISTANT', 'Trả lời') } };
    });
    await renderScreen(<AssistantScreen />);
    await screen.findByText('Trợ lý an toàn Secure Shark');
    await fireEvent.changeText(screen.getByLabelText('Câu hỏi cho trợ lý'), 'Link này có an toàn không');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi' }));

    await fireEvent.press(await screen.findByRole('button', { name: 'Gửi lại câu hỏi' }));
    expect(await screen.findByText('Trả lời')).toBeTruthy();
    const [first, second] = api.calls('POST', PATH).map((c) => (c.body as { clientMessageId: string }).clientMessageId);
    expect(second).toBe(first);
    expect(screen.queryByRole('button', { name: 'Gửi lại câu hỏi' })).toBeNull();
  });

  // AC-1 (app side) and AC-6: stored history, delete after confirming
  it('shows stored history and deletes it after confirmation', async () => {
    jest.spyOn(Alert, 'alert').mockImplementation((_t, _m, buttons?: AlertButton[]) => {
      (buttons?.find((b) => b.text === 'Xoá lịch sử') ?? buttons?.find((b) => b.text === 'Xoá'))?.onPress?.();
    });
    const api = server([msg(1, 'USER', 'Câu cũ'), msg(2, 'ASSISTANT', 'Trả lời cũ', { fallback: true })]).on('DELETE', PATH, { status: 204 });
    await renderScreen(<AssistantScreen />);
    expect(await screen.findByText('Câu cũ')).toBeTruthy();
    expect(screen.getByText('Trả lời cũ')).toBeTruthy();

    await fireEvent.press(screen.getByRole('button', { name: 'Tuỳ chọn' }));
    await waitFor(() => expect(api.calls('DELETE', PATH)).toHaveLength(1));
    await waitFor(() => expect(screen.queryByText('Câu cũ')).toBeNull());
    expect(screen.getByRole('button', { name: 'Người gọi bảo giữ bí mật, không được cúp máy thì sao?' })).toBeTruthy();
  });

  // AC-7: flag off
  it('shows a disabled state when the assistant is switched off', async () => {
    const api = server([], { ASSISTANT: false });
    await renderScreen(<AssistantScreen />);
    expect(await screen.findByText('Trợ lý AI đang tạm tắt')).toBeTruthy();
    expect(screen.queryByLabelText('Câu hỏi cho trợ lý')).toBeNull();
    expect(api.calls('POST', PATH)).toHaveLength(0);
  });
});

describe('assistant entries', () => {
  it('is hidden in the Tin nhắn tab while the assistant is off', async () => {
    const api = server([], { ASSISTANT: false })
      .on('GET', '/v1/conversations', { status: 200, body: { items: [], nextCursor: null } })
      .on('GET', '/v1/payees', { status: 200, body: [] })
      .on('GET', '/v1/me/chat-scan', { status: 200, body: { enabled: true, noticeSeen: true } });
    await renderScreen(<ChatListScreen />);
    expect(await screen.findByText('Tin nhắn')).toBeTruthy();
    await waitFor(() => expect(api.calls('GET', '/v1/features')).toHaveLength(1));
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Trợ lý AI, đã ghim, hỏi đáp về lừa đảo' })).toBeNull());
  });
  it('is pinned at the top of the Tin nhắn tab and floats on Home', async () => {
    server()
      .on('GET', '/v1/conversations', { status: 200, body: { items: [], nextCursor: null } })
      .on('GET', '/v1/payees', { status: 200, body: [] })
      .on('GET', '/v1/me/chat-scan', { status: 200, body: { enabled: true, noticeSeen: true } })
      .on('GET', '/v1/me', { status: 200, body: me() });
    const list = await renderScreen(<ChatListScreen />);
    await fireEvent.press(await screen.findByRole('button', { name: 'Trợ lý AI, đã ghim, hỏi đáp về lừa đảo' }));
    expect(Router.router.push).toHaveBeenCalledWith('/assistant');
    // P20 fix: a pin icon instead of the "Ghim" text badge
    expect(screen.queryByText('Ghim')).toBeNull();
    // P20 fix: "Nhắn tin mới" opens the people search in chat mode, not the transfer flow
    await fireEvent.press(screen.getByRole('button', { name: 'Nhắn tin mới' }));
    expect(Router.router.push).toHaveBeenLastCalledWith({ pathname: '/find', params: { purpose: 'chat' } });
    list.unmount();

    await renderScreen(<HomeScreen />);
    await fireEvent.press(await screen.findByRole('button', { name: 'Mở trợ lý AI chống lừa đảo' }));
    expect(Router.router.push).toHaveBeenLastCalledWith('/assistant');
  });

});

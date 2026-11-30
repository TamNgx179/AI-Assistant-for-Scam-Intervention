import { act, fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';
import { Alert, type AlertButton } from 'react-native';

import type { ChatMessage, Conversation } from '@/api/chatTypes';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { ChatListScreen } from '../ChatListScreen';
import { ChatThreadScreen } from '../ChatThreadScreen';

const params = (Router as unknown as { __params: Record<string, string> }).__params;
const CID = 'c-1';
const PATH = `/v1/conversations/${CID}`;

const conversation = (overrides: Partial<Conversation> = {}): Conversation => ({
  id: CID,
  peer: { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null, deleted: false },
  lastMessage: { seq: 2, kind: 'TEXT', preview: 'Tối nay rảnh không?', fromMe: false, createdAt: '2026-11-29T03:00:00Z' },
  unread: 2,
  myReadSeq: 0,
  peerReadSeq: 1,
  risk: null,
  blockedByMe: false,
  canSend: true,
  updatedAt: '2026-11-29T03:00:00Z',
  ...overrides,
});

const message = (seq: number, overrides: Partial<ChatMessage> = {}): ChatMessage => ({
  id: 'm-' + seq,
  seq,
  kind: 'TEXT',
  text: 'Tin ' + seq,
  imageUrl: null,
  width: null,
  height: null,
  fromMe: false,
  clientMessageId: null,
  createdAt: `2026-11-29T03:0${seq}:00Z`,
  ...overrides,
});

function server(conv = conversation(), items: ChatMessage[] = [message(1, { fromMe: true, text: 'Chào bạn', clientMessageId: 'x' }), message(2)]) {
  return fakeServer()
    .install()
    .on('GET', '/v1/features', { status: 200, body: { features: {} } })
    .on('GET', '/v1/me/chat-scan', { status: 200, body: { enabled: true, noticeSeen: true } })
    .on('GET', PATH, { status: 200, body: conv })
    .on('GET', `${PATH}/messages`, (request) => ({
      status: 200,
      body: { items: request.path.includes('after=') ? [] : items, hasOlder: false, peerReadSeq: conv.peerReadSeq },
    }))
    .on('PUT', `${PATH}/read`, { status: 204 })
    .on('GET', '/v1/transfers', { status: 200, body: { items: [], nextCursor: null } });
}

beforeEach(() => {
  jest.restoreAllMocks();
  for (const key of Object.keys(params)) delete params[key];
  (Router.router.push as jest.Mock).mockClear();
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('chat list', () => {
  // AC-1 / AC-2 (list side)
  it('shows conversations with name, preview, unread count and a scam marker', async () => {
    server()
      .on('GET', '/v1/conversations', { status: 200, body: { items: [conversation({ risk: 'HIGH' })], nextCursor: null } })
      .on('GET', '/v1/payees', { status: 200, body: [] });
    await renderScreen(<ChatListScreen />);

    const row = await screen.findByRole('button', { name: '@lan.anh, Tối nay rảnh không?, 2 tin chưa đọc, có cảnh báo lừa đảo' });
    expect(screen.getByText('2')).toBeTruthy();
    await fireEvent.press(row);
    expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/chat/[id]', params: { id: CID } });
  });

  // P18 consent: scanning stays off until the notice is answered
  it('asks once before scanning and records a refusal', async () => {
    const api = server()
      .on('GET', '/v1/conversations', { status: 200, body: { items: [], nextCursor: null } })
      .on('GET', '/v1/payees', { status: 200, body: [] })
      .on('GET', '/v1/me/chat-scan', { status: 200, body: { enabled: true, noticeSeen: false } })
      .on('POST', '/v1/me/chat-scan/notice', { status: 200, body: { enabled: true, noticeSeen: true } })
      .on('PUT', '/v1/me/chat-scan', { status: 200, body: { enabled: false, noticeSeen: true } });
    await renderScreen(<ChatListScreen />);

    expect(await screen.findByText('Bảo vệ khỏi lừa đảo qua tin nhắn')).toBeTruthy();
    expect(screen.getByText(/che trước khi gửi; ảnh không bao giờ được gửi/)).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Tắt quét' }));

    await waitFor(() => expect(api.calls('PUT', '/v1/me/chat-scan')[0]?.body).toEqual({ enabled: false }));
    expect(api.calls('POST', '/v1/me/chat-scan/notice')).toHaveLength(1);
    await waitFor(() => expect(screen.queryByText('Bảo vệ khỏi lừa đảo qua tin nhắn')).toBeNull());
  });

  it('opens a chat from a saved payee', async () => {
    server()
      .on('GET', '/v1/conversations', { status: 200, body: { items: [], nextCursor: null } })
      .on('GET', '/v1/payees', { status: 200, body: [{ id: 'p-1', accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null, nickname: 'Lan', createdAt: '2026-11-20T00:00:00Z' }] })
      .on('POST', '/v1/conversations', { status: 200, body: conversation() });
    await renderScreen(<ChatListScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: 'Nhắn tin cho Lan' }));
    await waitFor(() => expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/chat/[id]', params: { id: CID } }));
  });
});

describe('chat thread', () => {
  // AC-2 / AC-5 / AC-11
  it('shows messages and the pair transfers in one timeline, marks them read and sends with a client id', async () => {
    params.id = CID;
    const api = server().on('GET', '/v1/transfers', {
      status: 200,
      body: { items: [{ id: 't-1', direction: 'OUT', status: 'RELEASED', amountMinor: 200_000, version: 1, createdAt: '2026-11-29T03:05:00Z',
        counterparty: { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null } }], nextCursor: null },
    }).on('POST', `${PATH}/messages`, (request) => ({
      status: 201,
      body: message(3, { fromMe: true, text: (request.body as { text: string }).text, clientMessageId: (request.body as { clientMessageId: string }).clientMessageId }),
    }));
    await renderScreen(<ChatThreadScreen />);

    expect(await screen.findByText('Chào bạn')).toBeTruthy();
    expect(screen.getByText('Tin 2')).toBeTruthy();
    expect(await screen.findByRole('button', { name: 'Bạn đã chuyển 200.000 ₫, Chuyển tiền thành công' })).toBeTruthy();
    expect(screen.getByText('Đã xem')).toBeTruthy();
    expect(api.calls('GET', '/v1/transfers')[0].path).toContain('peer=9876543210');
    await waitFor(() => expect(api.calls('PUT', `${PATH}/read`)[0]?.body).toEqual({ seq: 2 }));

    await fireEvent.changeText(screen.getByLabelText('Tin nhắn'), '  Ok nhé  ');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi' }));
    expect(await screen.findByText('Ok nhé')).toBeTruthy();
    const sent = api.calls('POST', `${PATH}/messages`)[0].body as { kind: string; text: string; clientMessageId: string };
    expect(sent).toMatchObject({ kind: 'TEXT', text: 'Ok nhé' });
    expect(sent.clientMessageId).toMatch(/^[0-9a-f-]{36}$/);
  });

  // EC-4: a failed send keeps the text and retries with the same client id
  it('retries a failed send with the same client message id', async () => {
    params.id = CID;
    let attempt = 0;
    const api = server().on('POST', `${PATH}/messages`, (request) => (++attempt === 1
      ? { status: 429, body: { code: 'RATE_LIMITED' }, headers: { 'Retry-After': '5' } }
      : { status: 201, body: message(3, { fromMe: true, text: 'Alo', clientMessageId: (request.body as { clientMessageId: string }).clientMessageId }) }));
    await renderScreen(<ChatThreadScreen />);
    await screen.findByText('Chào bạn');

    await fireEvent.changeText(screen.getByLabelText('Tin nhắn'), 'Alo');
    await fireEvent.press(screen.getByRole('button', { name: 'Gửi' }));
    await fireEvent.press(await screen.findByRole('button', { name: 'Gửi lại tin nhắn' }));

    await waitFor(() => expect(api.calls('POST', `${PATH}/messages`)).toHaveLength(2));
    const [first, second] = api.calls('POST', `${PATH}/messages`).map((c) => (c.body as { clientMessageId: string }).clientMessageId);
    expect(second).toBe(first);
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Gửi lại tin nhắn' })).toBeNull());
  });

  // AC-6 (app side) / AC-9
  it('warns about a risky chat, reports it and blocks the person', async () => {
    params.id = CID;
    jest.spyOn(Alert, 'alert').mockImplementation((_t, _m, buttons?: AlertButton[]) => {
      (buttons?.find((b) => b.text === 'Lừa đảo, giả mạo') ?? buttons?.find((b) => b.style === 'destructive'))?.onPress?.();
    });
    const api = server(conversation({ risk: 'HIGH' }))
      .on('POST', `${PATH}/report`, { status: 204 })
      .on('POST', `${PATH}/block`, { status: 200, body: conversation({ risk: 'HIGH', blockedByMe: true, canSend: false }) });
    await renderScreen(<ChatThreadScreen />);

    expect(await screen.findByText('Cuộc trò chuyện có dấu hiệu lừa đảo')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Báo cáo' }));
    await waitFor(() => expect(api.calls('POST', `${PATH}/report`)[0]?.body).toEqual({ reason: 'Lừa đảo, giả mạo' }));

    await fireEvent.press(screen.getByRole('button', { name: 'Chặn' }));
    expect(await screen.findByText('Bạn đã chặn người này.')).toBeTruthy();
    expect(screen.queryByLabelText('Tin nhắn')).toBeNull();
    expect(screen.getByRole('button', { name: 'Bỏ chặn' })).toBeTruthy();
  });

  // AC-10
  it('closes the composer when the peer deleted their account', async () => {
    params.id = CID;
    server(conversation({ peer: { accountNumber: null, username: null, avatarUrl: null, deleted: true }, canSend: false }));
    await renderScreen(<ChatThreadScreen />);
    expect(await screen.findByText('Tài khoản này không còn tồn tại.')).toBeTruthy();
    expect(screen.getByText('Tài khoản đã xoá')).toBeTruthy();
    expect(screen.queryByLabelText('Tin nhắn')).toBeNull();
  });

  it('opens the transfer screen for this person from the + menu', async () => {
    params.id = CID;
    server();
    await renderScreen(<ChatThreadScreen />);
    await screen.findByText('Chào bạn');
    await fireEvent.press(screen.getByRole('button', { name: 'Thêm ảnh hoặc chuyển tiền' }));
    await fireEvent.press(screen.getByRole('button', { name: 'Chuyển tiền' }));
    expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/transfer/amount', params: { account: '9876543210' } });
  });
  // AC-11: polls only for newer messages while open
  it('polls for newer messages after the last seq while the thread is open', async () => {
    params.id = CID;
    const api = server();
    const view = await renderScreen(<ChatThreadScreen />);
    await screen.findByText('Chào bạn');
    await act(() => new Promise((resolve) => setTimeout(resolve, 3300)));
    expect(api.calls('GET', `${PATH}/messages`).some((c) => c.path.endsWith('after=2'))).toBe(true);
    const before = api.calls('GET', `${PATH}/messages`).length;
    view.unmount();
    await act(() => new Promise((resolve) => setTimeout(resolve, 3300)));
    expect(api.calls('GET', `${PATH}/messages`).length).toBe(before);
  });

});

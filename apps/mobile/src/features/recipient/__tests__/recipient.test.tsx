import { fireEvent, screen, waitFor } from '@testing-library/react-native';
import * as Router from 'expo-router';

import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { FindRecipientScreen } from '../FindRecipientScreen';

const params = (Router as unknown as { __params: Record<string, string> }).__params;
const lan = { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null };
const nam = { accountNumber: '9123456780', username: 'nam.tran', avatarUrl: '/v1/accounts/9123456780/avatar?v=1' };
const other = { ...lan, self: false };

beforeEach(() => {
  for (const key of Object.keys(params)) delete params[key];
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: null, notice: null });
});

const typeQuery = async (value: string) => fireEvent.changeText(screen.getByLabelText('Username hoặc số tài khoản'), value);

describe('find recipient', () => {
  // AC-2 / rule 11
  it('lists matching people while typing, with @username and account number, and no search buttons', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/search', { status: 200, body: [lan, nam] });
    await renderScreen(<FindRecipientScreen />);

    expect(screen.queryByRole('button', { name: 'Tìm' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Quét QR' })).toBeNull();

    await typeQuery('an');

    expect(await screen.findByText('@lan.anh')).toBeTruthy();
    expect(screen.getByText('STK 9876 543 210')).toBeTruthy();
    expect(screen.getByText('@nam.tran')).toBeTruthy();
    expect(screen.getByText('STK 9123 456 780')).toBeTruthy();
    expect(server.calls('GET', '/v1/accounts/search').map((call) => call.path)).toEqual(['/v1/accounts/search?q=an']);
  });

  it('searches account numbers by their first digits and waits for two characters', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/search', { status: 200, body: [lan] });
    await renderScreen(<FindRecipientScreen />);

    await typeQuery('9');
    // One character searches nothing; the old "type at least 2" hint line was removed on request.
    await new Promise((resolve) => setTimeout(resolve, 400));
    expect(server.calls('GET', '/v1/accounts/search')).toHaveLength(0);

    await typeQuery('@98');
    expect(await screen.findByText('@lan.anh')).toBeTruthy();
    expect(server.calls('GET', '/v1/accounts/search').map((call) => call.path)).toEqual(['/v1/accounts/search?q=98']);
  });

  it('says when nobody matches', async () => {
    fakeServer().install().on('GET', '/v1/accounts/search', { status: 200, body: [] });
    await renderScreen(<FindRecipientScreen />);

    await typeQuery('khong.ai');

    expect(await screen.findByText('Không tìm thấy')).toBeTruthy();
  });

  // AC-5 (P5) through the list
  it('opens the chosen person and saves them to payees', async () => {
    const server = fakeServer().install();
    server
      .on('GET', '/v1/accounts/search', { status: 200, body: [lan] })
      .on('POST', '/v1/payees', { status: 201, body: { id: 'p-1', ...lan, nickname: null, createdAt: '2026-11-24T00:00:00Z' } });
    await renderScreen(<FindRecipientScreen />);

    await typeQuery('lan');
    await fireEvent.press(await screen.findByRole('button', { name: '@lan.anh, số tài khoản 9876543210' }));

    expect(await screen.findByText('STK 9876 ••• 210')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Chuyển tiền' }));
    expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/transfer/amount', params: { account: '9876543210' } });
    await fireEvent.press(screen.getByRole('button', { name: 'Lưu vào danh bạ' }));

    expect(await screen.findByRole('button', { name: 'Đã có trong danh bạ' })).toBeDisabled();
    expect(server.calls('POST', '/v1/payees')[0].body).toEqual({ recipient: '9876543210' });

    await fireEvent.press(screen.getByRole('button', { name: 'Chọn người khác' }));
    expect(await screen.findByLabelText('Username hoặc số tài khoản')).toBeTruthy();
  });

  // P23c AC-4 / EC-4: one tap opens the person even while the list is being replaced by more typing.
  it('opens the person with one tap while the user keeps typing', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/search', { status: 200, body: [lan] });
    await renderScreen(<FindRecipientScreen />);
    await typeQuery('lan');
    const row = await screen.findByRole('button', { name: '@lan.anh, số tài khoản 9876543210' });
    // The next keystroke starts a new debounce; the visible row must still take the tap.
    await fireEvent.changeText(screen.getByLabelText('Username hoặc số tài khoản'), 'lan.');
    await fireEvent.press(row);
    expect(await screen.findByText('STK 9876 ••• 210')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Chuyển tiền' })).toBeTruthy();
  });
  // P5 EC-8
  it('reports a recipient already in the payee list', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/search', { status: 200, body: [lan] }).on('POST', '/v1/payees', { status: 409, body: { code: 'PAYEE_EXISTS' } });
    await renderScreen(<FindRecipientScreen />);

    await typeQuery('lan');
    await fireEvent.press(await screen.findByRole('button', { name: '@lan.anh, số tài khoản 9876543210' }));
    await fireEvent.press(await screen.findByRole('button', { name: 'Lưu vào danh bạ' }));

    expect(await screen.findByText('Người này đã có trong danh bạ.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Đã có trong danh bạ' })).toBeDisabled();
  });

  // P5 AC-5 (QR) / EC-6
  it('opens a scanned QR directly and rejects a foreign code', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/lookup', (request) =>
      request.path.includes('frauddetection')
        ? { status: 200, body: other }
        : { status: 400, body: { code: 'LOOKUP_QUERY_INVALID' } },
    );
    params.q = 'https://evil.example/pay';
    const { unmount } = await renderScreen(<FindRecipientScreen />);
    expect(await screen.findByText('Mã QR này không phải mã nhận tiền của Secure Shark.')).toBeTruthy();
    await unmount();

    params.q = 'frauddetection://pay?account=9876543210';
    await renderScreen(<FindRecipientScreen />);
    expect(await screen.findByText('@lan.anh')).toBeTruthy();
    expect(screen.getByText('STK 9876 ••• 210')).toBeTruthy();
  });

  // P5 EC-7
  it('recognises the caller from a QR and offers no save', async () => {
    fakeServer().install().on('GET', '/v1/accounts/lookup', { status: 200, body: { ...other, self: true } });
    params.q = 'frauddetection://pay?account=1234567890';
    await renderScreen(<FindRecipientScreen />);

    expect(await screen.findByText('Đây là tài khoản của bạn.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Lưu vào danh bạ' })).toBeNull();
  });

  it('shows a search failure', async () => {
    fakeServer().install().on('GET', '/v1/accounts/search', { status: 429, body: { code: 'RATE_LIMITED' } });
    await renderScreen(<FindRecipientScreen />);

    await typeQuery('lan');

    await waitFor(() => expect(screen.getByText(/Bạn thao tác quá nhanh/)).toBeTruthy());
  });
});

describe('recent recipients and payees', () => {
  const sent = (id: string, who: { accountNumber: string; username: string; avatarUrl: string | null }, direction: 'IN' | 'OUT' = 'OUT') => ({
    id, direction, status: 'RELEASED', amountMinor: 100_000, version: 1, createdAt: '2026-11-28T03:00:00Z', counterparty: who,
  });

  // AC-3 (MoMo-style shortcuts)
  it('shows people recently paid and saved payees, and opens the amount screen on tap', async () => {
    (Router.router.push as jest.Mock).mockClear();
    useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
    fakeServer()
      .install()
      .on('GET', '/v1/transfers', {
        status: 200,
        body: { items: [sent('t-1', lan), sent('t-2', nam, 'IN'), sent('t-3', lan)], nextCursor: null },
      })
      .on('GET', '/v1/payees', { status: 200, body: [{ id: 'p-1', ...nam, nickname: 'Anh Nam', createdAt: '2026-11-20T00:00:00Z' }] });
    await renderScreen(<FindRecipientScreen />);

    expect(await screen.findByRole('button', { name: 'Chuyển tiền cho @lan.anh, số tài khoản 9876543210' })).toBeTruthy();
    expect(screen.getByText('Người nhận gần đây')).toBeTruthy();
    expect(screen.getAllByRole('button', { name: 'Chuyển tiền cho @lan.anh, số tài khoản 9876543210' })).toHaveLength(1);
    expect(screen.queryByRole('button', { name: 'Chuyển tiền cho @nam.tran, số tài khoản 9123456780' })).toBeNull();
    expect(await screen.findByRole('button', { name: 'Chuyển tiền cho Anh Nam, số tài khoản 9123456780' })).toBeTruthy();

    await fireEvent.press(screen.getByRole('button', { name: 'Chuyển tiền cho @lan.anh, số tài khoản 9876543210' }));
    expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/transfer/amount', params: { account: '9876543210' } });

    await typeQuery('la');
    await waitFor(() => expect(screen.queryByText('Người nhận gần đây')).toBeNull());
  });
});

describe('new message from the Tin nhắn tab (purpose=chat)', () => {
  const conversation = { id: 'c-1', peer: lan, lastMessage: null, unread: 0, updatedAt: '2026-11-30T00:00:00Z' };

  // P20 fix: the chat tab's search must open a chat, never the transfer amount screen
  it('opens a chat with the chosen search result and offers no transfer or QR shortcut', async () => {
    (Router.router.push as jest.Mock).mockClear();
    params.purpose = 'chat';
    const server = fakeServer().install();
    server.on('GET', '/v1/accounts/search', { status: 200, body: [lan] });
    server.on('POST', '/v1/conversations', { status: 201, body: conversation });
    await renderScreen(<FindRecipientScreen />);

    expect(screen.getByText('Nhắn tin mới')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Quét mã QR để chuyển tiền' })).toBeNull();

    await typeQuery('lan');
    await fireEvent.press(await screen.findByRole('button', { name: '@lan.anh, số tài khoản 9876543210' }));

    await waitFor(() => expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/chat/[id]', params: { id: 'c-1' } }));
    expect(server.calls('POST', '/v1/conversations')).toHaveLength(1);
    expect(Router.router.push).not.toHaveBeenCalledWith(expect.objectContaining({ pathname: '/transfer/amount' }));
    expect(screen.queryByRole('button', { name: 'Chuyển tiền' })).toBeNull();
  });

  it('opens a chat from a recent person and shows why a chat cannot start', async () => {
    (Router.router.push as jest.Mock).mockClear();
    params.purpose = 'chat';
    useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
    const server = fakeServer()
      .install()
      .on('GET', '/v1/transfers', {
        status: 200,
        body: { items: [{ id: 't-1', direction: 'OUT', status: 'RELEASED', amountMinor: 100_000, version: 1, createdAt: '2026-11-28T03:00:00Z', counterparty: lan }], nextCursor: null },
      })
      .on('GET', '/v1/payees', { status: 200, body: [] })
      .on('POST', '/v1/conversations', { status: 403, body: { code: 'FEATURE_DISABLED' } });
    await renderScreen(<FindRecipientScreen />);

    expect(await screen.findByText('Gần đây')).toBeTruthy();
    await fireEvent.press(await screen.findByRole('button', { name: 'Nhắn tin cho @lan.anh, số tài khoản 9876543210' }));

    await waitFor(() => expect(server.calls('POST', '/v1/conversations')).toHaveLength(1));
    expect(Router.router.push).not.toHaveBeenCalled();
    expect(await screen.findByText(/tạm tắt|tạm ngừng|không khả dụng/i)).toBeTruthy();
  });
});

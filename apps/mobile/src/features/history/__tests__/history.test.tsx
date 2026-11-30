import { fireEvent, screen } from '@testing-library/react-native';
import * as Router from 'expo-router';

import type { Transfer } from '@/api/transferTypes';
import { useSession } from '@/session/store';
import { fakeServer, me } from '@/test/fakeServer';
import { renderScreen } from '@/test/render';

import { HistoryScreen } from '../HistoryScreen';

const transfer = (id: string, overrides: Partial<Transfer> = {}): Transfer => ({
  id,
  direction: 'OUT',
  status: 'RELEASED',
  amountMinor: 200_000,
  note: null,
  version: 1,
  createdAt: '2026-11-28T03:00:00Z',
  counterparty: { accountNumber: '9876543210', username: 'lan.anh', avatarUrl: null },
  ...overrides,
});

beforeEach(() => {
  (Router.router.push as jest.Mock).mockClear();
  useSession.setState({ status: 'signedIn', accessToken: 'access-1', me: me() as never, notice: null });
});

describe('history', () => {
  it('shows an empty state for each filter as accessible tabs', async () => {
    fakeServer().install().on('GET', '/v1/transfers', { status: 200, body: { items: [], nextCursor: null } });
    await renderScreen(<HistoryScreen />);
    expect(await screen.findByText('Chưa có giao dịch')).toBeTruthy();

    await fireEvent.press(screen.getByRole('tab', { name: 'Nhận về' }));
    expect(screen.getByText('Chưa nhận tiền lần nào')).toBeTruthy();
    expect(screen.getByRole('tab', { name: 'Nhận về' }).props.accessibilityState).toMatchObject({ selected: true });

    await fireEvent.press(screen.getByRole('tab', { name: 'Chuyển đi' }));
    expect(screen.getByText('Chưa chuyển tiền lần nào')).toBeTruthy();
  });

  it('lists transfers, loads the next page with the cursor and opens a transfer', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/transfers', (request) =>
      request.path.includes('cursor=c2')
        ? { status: 200, body: { items: [transfer('t-3', { direction: 'IN', amountMinor: 50_000 })], nextCursor: null } }
        : { status: 200, body: { items: [transfer('t-1'), transfer('t-2', { status: 'HELD' })], nextCursor: 'c2' } },
    );
    await renderScreen(<HistoryScreen />);

    expect(await screen.findByRole('button', { name: 'Chuyển 200.000 ₫, Chuyển tiền thành công' })).toBeTruthy();
    expect(screen.getAllByText('@lan.anh')).toHaveLength(2);
    // A held transfer has not moved money yet, so it shows no minus sign.
    expect(screen.getByText('−200.000 ₫')).toBeTruthy();
    expect(screen.getByText('200.000 ₫')).toBeTruthy();

    await fireEvent.press(screen.getByRole('button', { name: 'Tải thêm giao dịch' }));
    expect(await screen.findByText('+50.000 ₫')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Nhận 50.000 ₫, Nhận tiền thành công' })).toBeTruthy();
    expect(server.calls('GET', '/v1/transfers').map((call) => call.path)).toEqual([
      '/v1/transfers?limit=25',
      '/v1/transfers?limit=25&cursor=c2',
    ]);
    expect(screen.queryByRole('button', { name: 'Tải thêm giao dịch' })).toBeNull();

    await fireEvent.press(screen.getByRole('tab', { name: 'Nhận về' }));
    expect(screen.queryAllByText('−200.000 ₫')).toHaveLength(0);

    await fireEvent.press(screen.getByText('+50.000 ₫'));
    expect(Router.router.push).toHaveBeenCalledWith({ pathname: '/transfers/[id]', params: { id: 't-3' } });
  });

  it('shows the server error and offers a retry', async () => {
    const server = fakeServer().install();
    server.on('GET', '/v1/transfers', 'network-error');
    await renderScreen(<HistoryScreen />);
    expect(await screen.findByRole('button', { name: 'Thử tải lại' })).toBeTruthy();

    server.on('GET', '/v1/transfers', { status: 200, body: { items: [transfer('t-1')], nextCursor: null } });
    await fireEvent.press(screen.getByRole('button', { name: 'Thử tải lại' }));
    expect(await screen.findByText('@lan.anh')).toBeTruthy();
  });
});

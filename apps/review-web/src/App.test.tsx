import { QueryClient } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { App } from './App';
import { resetSession } from './session/session';
import { fakeServer, reviewer, session } from './test/fakeServer';
import { page } from './test/reviewFixtures';

function renderApp(path: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(<App initialPath={path} client={client} />);
}

beforeEach(() => resetSession());

describe('session start', () => {
  // EC-4 / AC-3
  it('restores the session from the cookie and opens the transfers page without asking to log in', async () => {
    const server = fakeServer().on('POST', '/v1/auth/web/refresh', { status: 200, body: session() }).on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();

    renderApp('/');

    expect(await screen.findByRole('heading', { name: 'Lệnh chuyển' })).toBeInTheDocument();
    expect(screen.getByText(reviewer.email)).toBeInTheDocument();
    expect(server.calls('POST', '/v1/auth/web/refresh')).toHaveLength(1);
    expect(screen.queryByRole('heading', { name: 'Đăng nhập' })).not.toBeInTheDocument();
  });

  it('shows the login page when there is no session', async () => {
    fakeServer().on('POST', '/v1/auth/web/refresh', { status: 401, body: { code: 'INVALID_REFRESH_TOKEN' } }).on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();

    renderApp('/transfers');

    expect(await screen.findByRole('heading', { name: 'Đăng nhập' })).toBeInTheDocument();
  });
});

describe('login', () => {
  beforeEach(() => {
    fakeServer().on('POST', '/v1/auth/web/refresh', { status: 401, body: { code: 'INVALID_REFRESH_TOKEN' } });
  });

  // AC-1
  it('signs a reviewer in and opens the transfers page', async () => {
    const server = fakeServer()
      .on('POST', '/v1/auth/web/refresh', { status: 401, body: { code: 'INVALID_REFRESH_TOKEN' } })
      .on('POST', '/v1/auth/web/login', { status: 200, body: session() })
      .on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    const user = userEvent.setup();
    renderApp('/login');

    await user.type(await screen.findByLabelText('Email'), '  Reviewer@Example.com ');
    await user.type(screen.getByLabelText('Mật khẩu'), 'secret-1');
    await user.click(screen.getByRole('button', { name: 'Đăng nhập' }));

    expect(await screen.findByRole('heading', { name: 'Lệnh chuyển' })).toBeInTheDocument();
    expect(server.calls('POST', '/v1/auth/web/login')[0].body).toEqual({ email: 'reviewer@example.com', password: 'secret-1' });
  });

  // AC-2
  it('tells a USER account to use the app', async () => {
    fakeServer()
      .on('POST', '/v1/auth/web/refresh', { status: 401, body: { code: 'INVALID_REFRESH_TOKEN' } })
      .on('POST', '/v1/auth/web/login', { status: 403, body: { code: 'REVIEWER_ONLY' } })
      .on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    const user = userEvent.setup();
    renderApp('/login');

    await user.type(await screen.findByLabelText('Email'), 'user@example.com');
    await user.type(screen.getByLabelText('Mật khẩu'), 'matkhau2024');
    await user.click(screen.getByRole('button', { name: 'Đăng nhập' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Tài khoản này không có quyền vào trang này');
    expect(screen.getByRole('heading', { name: 'Đăng nhập' })).toBeInTheDocument();
  });

  it('validates before calling the server', async () => {
    const server = fakeServer().on('POST', '/v1/auth/web/refresh', { status: 401, body: {} }).on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    const user = userEvent.setup();
    renderApp('/login');

    await user.click(await screen.findByRole('button', { name: 'Đăng nhập' }));

    expect(screen.getByText('Nhập email hợp lệ.')).toBeInTheDocument();
    expect(screen.getByText('Nhập mật khẩu.')).toBeInTheDocument();
    expect(screen.getByLabelText('Email')).toHaveAttribute('aria-invalid', 'true');
    expect(server.calls('POST', '/v1/auth/web/login')).toHaveLength(0);
  });

  // EC-9 / EC-10
  it('keeps what was typed when the network fails and explains a lockout', async () => {
    let attempt = 0;
    fakeServer()
      .on('POST', '/v1/auth/web/refresh', { status: 401, body: {} })
      .on('POST', '/v1/auth/web/login', () => {
        attempt += 1;
        return attempt === 1 ? { status: 429, body: { code: 'LOGIN_LOCKED' }, headers: { 'Retry-After': '840' } } : { status: 200, body: session() };
      })
      .on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    const user = userEvent.setup();
    renderApp('/login');
    await user.type(await screen.findByLabelText('Email'), 'reviewer@example.com');
    await user.type(screen.getByLabelText('Mật khẩu'), 'wrong-1');
    await user.click(screen.getByRole('button', { name: 'Đăng nhập' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Thử lại sau 14 phút');

    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new TypeError('offline'))));
    await user.click(screen.getByRole('button', { name: 'Đăng nhập' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Không kết nối được máy chủ');
    expect(screen.getByLabelText('Email')).toHaveValue('reviewer@example.com');
  });
});

describe('shell', () => {
  // EC-6
  it('signs out, clears the cookie on the server and returns to login', async () => {
    const server = fakeServer()
      .on('POST', '/v1/auth/web/refresh', { status: 200, body: session() })
      .on('POST', '/v1/auth/web/logout', { status: 204 })
      .on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    const user = userEvent.setup();
    renderApp('/transfers');

    await user.click(await screen.findByRole('button', { name: 'Đăng xuất' }));

    expect(await screen.findByRole('heading', { name: 'Đăng nhập' })).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Bạn đã đăng xuất.');
    expect(server.calls('POST', '/v1/auth/web/logout')[0].headers['X-Fraud-Review']).toBe('1');
  });

  it('shows the navigation with upcoming sections marked and a 404 for unknown paths', async () => {
    fakeServer().on('POST', '/v1/auth/web/refresh', { status: 200, body: session() }).on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    renderApp('/transfers');

    const nav = await screen.findByRole('navigation', { name: 'Điều hướng chính' });
    expect(within(nav).getByRole('link', { name: 'Lệnh chuyển' })).toHaveAttribute('aria-current', 'page');
    expect(within(nav).getByRole('link', { name: 'Thống kê' })).toHaveAttribute('href', '/stats');
    // P16: feature flags and statistics are both live.
    expect(within(nav).getByRole('link', { name: 'Feature flags' })).toHaveAttribute('href', '/flags');
  });

  it('renders a 404 page with a way back', async () => {
    fakeServer().on('POST', '/v1/auth/web/refresh', { status: 200, body: session() }).on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    renderApp('/khong-co');

    expect(await screen.findByRole('heading', { name: 'Không tìm thấy trang' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Về trang Lệnh chuyển' })).toHaveAttribute('href', '/transfers');
  });
});

describe('transfers page', () => {
  // AC-4 / EC-7
  it('shows filters, table headers and the empty state; filters live in the URL', async () => {
    fakeServer().on('POST', '/v1/auth/web/refresh', { status: 200, body: session() }).on('GET', '/v1/review/transfers', {status: 200, body: page([])}).on('GET', '/v1/review/transfers?status=HELD', {status: 200, body: page([])}).install();
    const user = userEvent.setup();
    renderApp('/transfers?status=HELD');

    expect(await screen.findByLabelText('Trạng thái')).toHaveValue('HELD');
    expect(await screen.findByText('Không có lệnh khớp bộ lọc')).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText('Rủi ro'), 'HIGH');
    expect(screen.getByLabelText('Rủi ro')).toHaveValue('HIGH');
    await user.click(screen.getByRole('button', { name: 'Xoá bộ lọc' }));
    await waitFor(() => expect(screen.getByLabelText('Trạng thái')).toHaveValue(''));
    expect(screen.getByLabelText('Rủi ro')).toHaveValue('');
  });
});

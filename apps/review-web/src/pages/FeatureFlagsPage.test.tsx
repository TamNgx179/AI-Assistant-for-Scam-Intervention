import { QueryClient } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { App } from '../App';
import { resetSession } from '../session/session';
import { admin, fakeServer, reviewer, session } from '../test/fakeServer';

const LIST = '/v1/admin/feature-flags';
const HISTORY = '/v1/admin/feature-flags/changes?limit=50';

import type { FeatureFlag } from '../api/client';

const flag = (key: string, title: string, enabled = true, version = 0, extra: Partial<FeatureFlag> = {}): FeatureFlag => ({
  key,
  title,
  description: `Mô tả ${title}.`,
  enabled,
  version,
  updatedAt: null,
  updatedBy: null,
  ...extra,
});

const FLAGS = [
  flag('REGISTRATION', 'Đăng ký tài khoản mới'),
  flag('RECIPIENT_SEARCH', 'Tìm người nhận khi gõ', true, 2, { updatedAt: '2026-11-26T03:05:00Z', updatedBy: 'admin@example.com' }),
];

function renderAs(user: typeof admin | typeof reviewer) {
  const server = fakeServer().on('POST', '/v1/auth/web/refresh', { status: 200, body: session('access-1', user) });
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return { server, view: () => render(<App initialPath="/flags" client={client} />) };
}

beforeEach(() => resetSession());

describe('feature flags (admin)', () => {
  // rule 9 / 14, AC-1 (console half)
  it('switches a flag off after a confirmation with a reason and shows the new history', async () => {
    let history: unknown[] = [];
    let flags = FLAGS;
    const { server, view } = renderAs(admin);
    server
      .on('GET', LIST, () => ({ status: 200, body: flags }))
      .on('GET', HISTORY, () => ({ status: 200, body: history }))
      .on('PUT', '/v1/admin/feature-flags/RECIPIENT_SEARCH', ({ body }) => {
        const saved = { ...FLAGS[1], enabled: false, version: 3, updatedBy: 'admin@example.com', updatedAt: '2026-11-26T04:00:00Z' };
        flags = [FLAGS[0], saved];
        history = [{ key: 'RECIPIENT_SEARCH', enabled: false, reason: (body as { reason: string }).reason, actorEmail: 'admin@example.com', changedAt: '2026-11-26T04:00:00Z' }];
        return { status: 200, body: saved };
      })
      .install();
    const user = userEvent.setup();
    view();

    expect(await screen.findByRole('heading', { name: 'Feature flags' })).toBeInTheDocument();
    expect(await screen.findByText('Chưa có thay đổi nào')).toBeInTheDocument();
    expect(screen.getByText('2/2 đang bật')).toBeInTheDocument();
    expect(screen.getByText(/Đổi lần cuối .* bởi admin@example.com/)).toBeInTheDocument();
    const search = screen.getByRole('switch', { name: 'Tìm người nhận khi gõ' });
    expect(search).toHaveAttribute('aria-checked', 'true');

    await user.click(search);
    const dialog = screen.getByRole('dialog', { name: 'Tắt “Tìm người nhận khi gõ”?' });
    expect(within(dialog).getByLabelText('Lý do (bắt buộc)')).toHaveFocus();
    await user.type(within(dialog).getByLabelText('Lý do (bắt buộc)'), '  Đang điều tra lạm dụng  ');
    await user.click(within(dialog).getByRole('button', { name: 'Tắt tính năng' }));

    expect(await screen.findByText(/Đã tắt “Tìm người nhận khi gõ”/)).toHaveAttribute('role', 'status');
    expect(server.calls('PUT', '/v1/admin/feature-flags/RECIPIENT_SEARCH')[0].body).toEqual({
      enabled: false,
      expectedVersion: 2,
      reason: 'Đang điều tra lạm dụng',
    });
    expect(await screen.findByRole('cell', { name: 'Đang điều tra lạm dụng' })).toBeInTheDocument();
    expect(screen.getByRole('switch', { name: 'Tìm người nhận khi gõ' })).toHaveAttribute('aria-checked', 'false');
    expect(screen.getByText('1/2 đang bật')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('needs a reason of at least 3 characters and sends nothing without it', async () => {
    const { server, view } = renderAs(admin);
    server.on('GET', LIST, { status: 200, body: FLAGS }).on('GET', HISTORY, { status: 200, body: [] }).install();
    const user = userEvent.setup();
    view();

    await user.click(await screen.findByRole('switch', { name: 'Đăng ký tài khoản mới' }));
    await user.type(screen.getByLabelText('Lý do (bắt buộc)'), ' a ');
    await user.click(screen.getByRole('button', { name: 'Tắt tính năng' }));

    expect(screen.getByText('Nhập ít nhất 3 ký tự.')).toBeInTheDocument();
    expect(screen.getByLabelText('Lý do (bắt buộc)')).toHaveAttribute('aria-invalid', 'true');
    expect(server.calls('PUT', '/v1/admin/feature-flags/REGISTRATION')).toHaveLength(0);
  });

  it('closes the dialog with Huỷ or Escape without changing anything', async () => {
    const { server, view } = renderAs(admin);
    server.on('GET', LIST, { status: 200, body: FLAGS }).on('GET', HISTORY, { status: 200, body: [] }).install();
    const user = userEvent.setup();
    view();

    await user.click(await screen.findByRole('switch', { name: 'Đăng ký tài khoản mới' }));
    await user.click(screen.getByRole('button', { name: 'Huỷ' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

    await user.click(screen.getByRole('switch', { name: 'Đăng ký tài khoản mới' }));
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(server.calls('PUT', '/v1/admin/feature-flags/REGISTRATION')).toHaveLength(0);
  });

  // EC-1 (console half)
  it('reloads the list and explains when someone else changed the flag first', async () => {
    const { server, view } = renderAs(admin);
    server
      .on('GET', LIST, { status: 200, body: FLAGS })
      .on('GET', HISTORY, { status: 200, body: [] })
      .on('PUT', '/v1/admin/feature-flags/REGISTRATION', { status: 409, body: { code: 'FLAG_VERSION_CONFLICT' } })
      .install();
    const user = userEvent.setup();
    view();

    await user.click(await screen.findByRole('switch', { name: 'Đăng ký tài khoản mới' }));
    await user.type(screen.getByLabelText('Lý do (bắt buộc)'), 'Tạm dừng đăng ký');
    await user.click(screen.getByRole('button', { name: 'Tắt tính năng' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Flag vừa được người khác đổi');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => expect(server.calls('GET', LIST).length).toBeGreaterThanOrEqual(2));
  });

  it('offers a retry when the list cannot be loaded', async () => {
    let fail = true;
    const { server, view } = renderAs(admin);
    server
      .on('GET', LIST, () => (fail ? { status: 503, body: { code: 'INTERNAL_ERROR' } } : { status: 200, body: FLAGS }))
      .on('GET', HISTORY, { status: 200, body: [] })
      .install();
    const user = userEvent.setup();
    view();

    expect(await screen.findByText('Không tải được dữ liệu')).toBeInTheDocument();
    fail = false;
    await user.click(screen.getByRole('button', { name: 'Thử lại' }));
    expect(await screen.findByRole('switch', { name: 'Đăng ký tài khoản mới' })).toBeInTheDocument();
  });
});

describe('feature flags (reviewer)', () => {
  // rule 14 / AC-5 (console half)
  it('shows flags and history read-only', async () => {
    const { server, view } = renderAs(reviewer);
    server
      .on('GET', LIST, { status: 200, body: FLAGS })
      .on('GET', HISTORY, {
        status: 200,
        body: [{ key: 'RECIPIENT_SEARCH', enabled: true, reason: 'Bật lại sau bảo trì', actorEmail: 'admin@example.com', changedAt: '2026-11-26T03:05:00Z' }],
      })
      .install();
    const user = userEvent.setup();
    view();

    expect(await screen.findByText(/Chỉ quản trị viên được thay đổi/)).toBeInTheDocument();
    const toggle = await screen.findByRole('switch', { name: 'Đăng ký tài khoản mới' });
    expect(toggle).toBeDisabled();
    await user.click(toggle);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(await screen.findByRole('cell', { name: 'Bật lại sau bảo trì' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'Tìm người nhận khi gõ' })).toBeInTheDocument();
    expect(screen.getByText('Kiểm duyệt')).toBeInTheDocument();
  });

  it('reaches the page from the side navigation', async () => {
    const { server } = renderAs(reviewer);
    server.on('GET', LIST, { status: 200, body: FLAGS }).on('GET', HISTORY, { status: 200, body: [] }).install();
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const user = userEvent.setup();
    render(<App initialPath="/transfers" client={client} />);

    await user.click(await screen.findByRole('link', { name: 'Feature flags' }));

    expect(await screen.findByRole('heading', { name: 'Feature flags' })).toBeInTheDocument();
  });
});

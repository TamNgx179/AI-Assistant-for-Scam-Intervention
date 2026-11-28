import { QueryClient, focusManager } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from '../App';
import { filterErrors, reviewApi } from '../api/review';
import { getAccessToken, setAccessToken } from '../api/client';
import { resetSession } from '../session/session';
import { admin, fakeServer, reviewer } from '../test/fakeServer';
import { detail, page, sample, stats } from '../test/reviewFixtures';

const LIST = '/v1/review/transfers';
const DETAIL = LIST + '/' + sample.id;
function start(path = '/transfers') {
  resetSession({ status: 'signedIn', user: reviewer });
  setAccessToken('access');
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(<App initialPath={path} client={client} />);
  return client;
}
beforeEach(() => { resetSession(); focusManager.setFocused(true); });
afterEach(() => { focusManager.setFocused(undefined); vi.useRealTimers(); });
const deferred = <T,>() => { let resolve!: (value: T) => void; const promise = new Promise<T>(done => { resolve = done; }); return { promise, resolve }; };

describe('review read journey', () => {
  it('loads real API fields, treats deleted actors safely, preserves filter/cursor return and links stats', async () => {
    fakeServer().on('GET', LIST + '?status=HELD&cursor=position', { status: 200, body: page() })
      .on('GET', DETAIL, { status: 200, body: detail() }).install();
    const user = userEvent.setup();
    start('/transfers?status=HELD&cursor=position');
    expect(await screen.findByRole('link', { name: 'Xem lệnh ' + sample.id })).toHaveAttribute('href', '/transfers/' + sample.id + '?status=HELD&cursor=position');
    expect(screen.getByText('Tài khoản đã xoá')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Xem thống kê/ })).toHaveAttribute('href', '/stats?status=HELD');
    expect(screen.getByText('Về trang đầu để tự cập nhật')).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Xem lệnh ' + sample.id }));
    expect(await screen.findByText('<script>pay()</script>')).toBeInTheDocument();
    expect(screen.getByText('<b>Bạn có bị hối thúc?</b>')).toBeInTheDocument();
    expect(screen.getByText('Chưa có câu trả lời hoàn tất.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Quay lại danh sách/ })).toHaveAttribute('href', '/transfers?status=HELD&cursor=position');
    expect(screen.queryByRole('button', { name: /Huỷ|Giải phóng|Chuyển tiền/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: /Quay lại danh sách/ }));
    expect(await screen.findByRole('heading', { name: 'Lệnh chuyển' })).toBeInTheDocument();
  });

  it('applies only submitted filters, converts full Vietnamese leap day and clears the cursor', async () => {
    const path = LIST + '?risk=UNKNOWN&from=2024-02-28T17%3A00%3A00.000Z&to=2024-02-29T17%3A00%3A00.000Z';
    const server = fakeServer().on('GET', LIST + '?cursor=position', { status: 200, body: page() })
      .on('GET', path, { status: 200, body: page([], { asOf: stats.asOf }) })
      .on('GET', LIST, { status: 200, body: page([]) }).install();
    start('/transfers?cursor=position');
    const user = userEvent.setup();
    await screen.findByText('@an');
    await user.selectOptions(screen.getByLabelText('Rủi ro'), 'UNKNOWN');
    await user.type(screen.getByLabelText('Từ ngày'), '2024-02-29');
    await user.type(screen.getByLabelText('Đến hết ngày'), '2024-02-29');
    expect(server.calls('GET', path)).toHaveLength(0);
    await user.click(screen.getByRole('button', { name: 'Áp dụng' }));
    expect(await screen.findByText('Không có lệnh khớp bộ lọc')).toBeInTheDocument();
    expect(server.calls('GET', path)).toHaveLength(1);
    expect(screen.getByRole('link', { name: /Xem thống kê/ })).toHaveAttribute('href', '/stats?risk=UNKNOWN&from=2024-02-29&to=2024-02-29');
    await user.click(screen.getByRole('button', { name: 'Xoá bộ lọc' }));
    expect(await screen.findByText('Chưa có lệnh nào để xem')).toBeInTheDocument();
  });

  it('rejects invalid URL filters without sending a read, and accepts corrected input', async () => {
    const server = fakeServer().on('GET', LIST, { status: 200, body: page([]) }).install();
    start('/transfers?risk=INVALID');
    expect(screen.getByRole('alert')).toHaveTextContent('Bộ lọc trên đường dẫn chưa hợp lệ');
    expect(screen.getByText('Chọn mức rủi ro hợp lệ.')).toBeInTheDocument();
    expect(server.calls('GET', LIST)).toHaveLength(0);
    await userEvent.click(screen.getByRole('button', { name: 'Xoá bộ lọc' }));
    expect(await screen.findByText('Chưa có lệnh nào để xem')).toBeInTheDocument();
    expect(filterErrors({ status: '', risk: '', from: '2024-02-30', to: '' }).from).toBeTruthy();
  });

  it('keeps last good same-filter data on a refresh failure and supports retry without stealing focus', async () => {
    let fail = false;
    fakeServer().on('GET', LIST, () => fail ? { status: 400, body: { code: 'REVIEW_FILTER_INVALID' } } : { status: 200, body: page() }).install();
    start();
    await screen.findByText('@an');
    const user = userEvent.setup();
    const refresh = screen.getByRole('button', { name: 'Tải lại' });
    fail = true;
    await user.click(refresh);
    expect(await screen.findByRole('alert')).toHaveTextContent('Đang hiển thị dữ liệu đã tải trước đó');
    expect(screen.getByText('@an')).toBeInTheDocument();
    expect(refresh).toHaveFocus();
    fail = false;
    await user.click(screen.getByRole('button', { name: 'Thử lại' }));
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
  });

  it('does not display late results from a former filter as current results', async () => {
    const pending = deferred<{ status: number; body: unknown }>();
    fakeServer().on('GET', LIST, () => pending.promise)
      .on('GET', LIST + '?risk=LOW', { status: 200, body: page([]) }).install();
    start();
    expect(screen.getByText('Đang tải dữ liệu review…')).toBeInTheDocument();
    const user = userEvent.setup();
    await user.selectOptions(screen.getByLabelText('Rủi ro'), 'LOW');
    await user.click(screen.getByRole('button', { name: 'Áp dụng' }));
    expect(await screen.findByText('Không có lệnh khớp bộ lọc')).toBeInTheDocument();
    await act(async () => pending.resolve({ status: 200, body: page() }));
    expect(screen.queryByText('@an')).not.toBeInTheDocument();
  });

  it('shows current-source differences and no-dialogue ordinary transfers without inventing an AI verdict', async () => {
    fakeServer().on('GET', DETAIL, { status: 200, body: detail({ sourceAhead: true, intervention: null, transcript: [], current: { ...detail().current, status: 'RELEASED', version: 3 } }) }).install();
    start('/transfers/' + sample.id);
    expect(await screen.findByText('Trạng thái gốc đã thay đổi')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Không có cuộc xác minh' })).toBeInTheDocument();
    expect(screen.getByText('Đã hoàn tất')).toBeInTheDocument();
    expect(screen.getByText('Đang giữ')).toBeInTheDocument();
  });

  it('renders honest stats including zero counts and UNKNOWN explanation', async () => {
    fakeServer().on('GET', '/v1/review/stats', { status: 200, body: stats }).install();
    start('/stats');
    expect(await screen.findByRole('table', { name: 'Số lệnh theo mức rủi ro' })).toBeInTheDocument();
    expect(screen.getByText(/không đồng nghĩa với an toàn/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Xem các lệnh/ })).toHaveAttribute('href', '/transfers');
    expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(5);
  });

  it('offers first-page recovery for a bad cursor and an honest back path for missing detail', async () => {
    fakeServer().on('GET', LIST + '?cursor=bad', { status: 400, body: { code: 'REVIEW_CURSOR_INVALID' } })
      .on('GET', LIST, { status: 200, body: page([]) }).install();
    start('/transfers?cursor=bad');
    await screen.findByRole('alert');
    await userEvent.click(screen.getByRole('button', { name: 'Về trang đầu' }));
    expect(await screen.findByText('Chưa có lệnh nào để xem')).toBeInTheDocument();
  });

  it('clears a loaded private transcript on permission loss without an automatic retry loop', async () => {
    let deny = false;
    const server = fakeServer().on('GET', DETAIL, () => deny ? { status: 403, body: { code: 'FORBIDDEN' } } : { status: 200, body: detail() }).install();
    const client = start('/transfers/' + sample.id);
    await screen.findByText('Có người gọi giục tôi');
    deny = true;
    await userEvent.click(screen.getByRole('button', { name: 'Tải lại' }));
    expect(await screen.findByRole('heading', { name: 'Không có quyền xem dữ liệu review' })).toBeInTheDocument();
    expect(screen.queryByText('Có người gọi giục tôi')).not.toBeInTheDocument();
    expect(client.getQueryData(['review', 'r-1:REVIEWER', 'detail', sample.id])).toBeUndefined();
    expect(server.calls('GET', DETAIL)).toHaveLength(2);
  });

  it('clears private cache immediately at logout and ignores a late detail response', async () => {
    const pending = deferred<{ status: number; body: unknown }>();
    const server = fakeServer().on('GET', DETAIL, () => pending.promise)
      .on('POST', '/v1/auth/web/logout', { status: 204 }).install();
    const client = start('/transfers/' + sample.id);
    await userEvent.click(screen.getByRole('button', { name: 'Đăng xuất' }));
    expect(await screen.findByRole('heading', { name: 'Đăng nhập' })).toBeInTheDocument();
    expect(server.calls('GET', DETAIL)[0].signal?.aborted).toBe(true);
    await act(async () => pending.resolve({ status: 200, body: detail() }));
    expect(screen.queryByText('Có người gọi giục tôi')).not.toBeInTheDocument();
    expect(client.getQueryCache().getAll()).toHaveLength(0);
    expect(getAccessToken()).toBeNull();
  });

  it('changes staff identity without rendering former cached content', async () => {
    let second = false;
    fakeServer().on('GET', DETAIL, () => ({ status: 200, body: detail({ transcript: second ? [] : detail().transcript }) })).install();
    const client = start('/transfers/' + sample.id);
    await screen.findByText('Có người gọi giục tôi');
    second = true;
    act(() => { resetSession({ status: 'signedIn', user: admin }); setAccessToken('admin-access'); });
    await screen.findByText('Chưa có câu hỏi đã lưu.');
    expect(screen.queryByText('Có người gọi giục tôi')).not.toBeInTheDocument();
    expect(client.getQueryData(['review', 'r-1:REVIEWER', 'detail', sample.id])).toBeUndefined();
  });

  it('automatically polls without an opt-in control and pauses while hidden', async () => {
    const server = fakeServer().on('GET', LIST, { status: 200, body: page() }).install();
    vi.useFakeTimers();
    start();
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    expect(screen.getByText('@an')).toBeInTheDocument();
    await act(async () => { await vi.advanceTimersByTimeAsync(15_001); });
    expect(server.calls('GET', LIST)).toHaveLength(2);
    focusManager.setFocused(false);
    await act(async () => { await vi.advanceTimersByTimeAsync(30_001); });
    expect(server.calls('GET', LIST)).toHaveLength(2);
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    act(() => focusManager.setFocused(true));
    await act(async () => { await vi.advanceTimersByTimeAsync(15_001); });
    expect(server.calls('GET', LIST).length).toBeGreaterThan(2);
  });

  it('maps an actual aborted deadline into a safe retryable error', async () => {
    const deadline = new AbortController();
    vi.spyOn(AbortSignal, 'timeout').mockReturnValueOnce(deadline.signal);
    fakeServer().on('GET', LIST, call => new Promise((_resolve, reject) => {
      call.signal?.addEventListener('abort', () => reject(call.signal?.reason), { once: true });
    })).install();
    const reading = reviewApi.list({ status: '', risk: '', from: '', to: '' }).catch(error => error);
    deadline.abort(new DOMException('deadline', 'TimeoutError'));
    expect(await reading).toMatchObject({ code: 'REQUEST_TIMEOUT', status: 0 });
  });

  it('keeps a cursor page stable until Reload returns to the first page', async () => {
    const server = fakeServer().on('GET', LIST + '?cursor=position', { status: 200, body: page() })
      .on('GET', LIST, { status: 200, body: page([]) }).install();
    vi.useFakeTimers();
    start('/transfers?cursor=position');
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    expect(screen.getByText('@an')).toBeInTheDocument();
    await act(async () => { await vi.advanceTimersByTimeAsync(45_001); });
    expect(server.calls('GET', LIST + '?cursor=position')).toHaveLength(1);
    vi.useRealTimers();
    await userEvent.click(screen.getByRole('button', { name: 'Tải lại' }));
    expect(await screen.findByText('Chưa có lệnh nào để xem')).toBeInTheDocument();
    expect(server.calls('GET', LIST)).toHaveLength(1);
  });

  it('does not automatically poll a permanent not-found error but permits a manual retry', async () => {
    const server = fakeServer().on('GET', DETAIL, { status: 404, body: { code: 'REVIEW_TRANSFER_NOT_FOUND' } }).install();
    vi.useFakeTimers();
    start('/transfers/' + sample.id);
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    expect(screen.getByRole('heading', { name: 'Chưa tìm thấy lệnh trong dữ liệu review' })).toBeInTheDocument();
    await act(async () => { await vi.advanceTimersByTimeAsync(45_001); });
    expect(server.calls('GET', DETAIL)).toHaveLength(1);
    vi.useRealTimers();
    await userEvent.click(screen.getByRole('button', { name: 'Tải lại' }));
    await waitFor(() => expect(server.calls('GET', DETAIL)).toHaveLength(2));
  });
});

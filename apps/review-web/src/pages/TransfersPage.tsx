import { Inbox } from 'lucide-react';
import { useId } from 'react';
import { useSearchParams } from 'react-router';

const STATUS = [
  { value: '', label: 'Tất cả trạng thái' },
  { value: 'HELD', label: 'Đang giữ' },
  { value: 'RELEASED', label: 'Đã thả' },
  { value: 'CANCELLED', label: 'Đã huỷ' },
  { value: 'EXPIRED', label: 'Hết hạn' },
];

const RISK = [
  { value: '', label: 'Mọi mức rủi ro' },
  { value: 'LOW', label: 'Thấp' },
  { value: 'MEDIUM', label: 'Trung bình' },
  { value: 'HIGH', label: 'Cao' },
];

const COLUMNS = ['Thời gian', 'Người chuyển', 'Người nhận', 'Số tiền', 'Rủi ro', 'Trạng thái'];

/**
 * Held / reviewed transfers. The review API arrives with transfers (P16); until then the filters
 * already drive the URL and the list shows an explanatory empty state instead of calling a missing route.
 */
export function TransfersPage() {
  const [params, setParams] = useSearchParams();
  const ids = { status: useId(), risk: useId(), from: useId(), to: useId() };
  const update = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value);
    else next.delete(key);
    setParams(next, { replace: true });
  };
  const active = ['status', 'risk', 'from', 'to'].some((key) => params.get(key));

  return (
    <section aria-labelledby="transfers-title">
      <div className="page-header">
        <div>
          <h1 id="transfers-title" className="title">
            Lệnh chuyển
          </h1>
          <p className="muted">Các lệnh bị giữ để xác minh và kết quả cuối cùng của chúng.</p>
        </div>
        <span className="pill" aria-live="polite">
          0 lệnh
        </span>
      </div>

      <form className="card filters" role="search" aria-label="Lọc lệnh chuyển" onSubmit={(event) => event.preventDefault()}>
        <div className="field">
          <label htmlFor={ids.status}>Trạng thái</label>
          <select id={ids.status} value={params.get('status') ?? ''} onChange={(event) => update('status', event.target.value)}>
            {STATUS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>
        <div className="field">
          <label htmlFor={ids.risk}>Rủi ro</label>
          <select id={ids.risk} value={params.get('risk') ?? ''} onChange={(event) => update('risk', event.target.value)}>
            {RISK.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>
        <div className="field">
          <label htmlFor={ids.from}>Từ ngày</label>
          <input id={ids.from} type="date" value={params.get('from') ?? ''} max={params.get('to') ?? undefined} onChange={(event) => update('from', event.target.value)} />
        </div>
        <div className="field">
          <label htmlFor={ids.to}>Đến ngày</label>
          <input id={ids.to} type="date" value={params.get('to') ?? ''} min={params.get('from') ?? undefined} onChange={(event) => update('to', event.target.value)} />
        </div>
        {active ? (
          <button type="button" className="button button--ghost filters__clear" onClick={() => setParams(new URLSearchParams(), { replace: true })}>
            Xoá bộ lọc
          </button>
        ) : null}
      </form>

      <div className="card table-card">
        <table className="table">
          <caption className="sr-only">Danh sách lệnh chuyển</caption>
          <thead>
            <tr>
              {COLUMNS.map((column) => (
                <th key={column} scope="col">
                  {column}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            <tr>
              <td colSpan={COLUMNS.length}>
                <div className="empty">
                  <span className="empty__icon">
                    <Inbox size={28} aria-hidden="true" />
                  </span>
                  <p className="empty__title">Chưa có lệnh nào cần xem</p>
                  <p className="muted">
                    Lệnh chuyển và hội thoại xác minh sẽ hiện ở đây khi tính năng chuyển tiền được bật. Bộ lọc đã sẵn sàng và được lưu trên đường dẫn.
                  </p>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  );
}

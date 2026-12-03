import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router';
import { ArrowLeft, Inbox, LockKeyhole, RefreshCw } from 'lucide-react';
import { ApiError } from '../api/client';
import { messageFor } from '../api/messages';
import { EMPTY_FILTERS, RISKS, STATUSES, filterErrors, type Participant, type ReadTime, type ReviewFilters } from '../api/review';

const DATE = new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'short', timeZone: 'Asia/Ho_Chi_Minh' });
export const when = (value: string | null) => value ? DATE.format(new Date(value)) : 'Chưa có';
export const money = (value: number) => new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND', maximumFractionDigits: 0 }).format(value);
export const person = (actor: Participant) => actor.deleted ? 'Tài khoản đã xoá' : actor.username ? '@' + actor.username : 'Tài khoản chưa có tên';
export const statusText = (value: string) => STATUSES[value as keyof typeof STATUSES] ?? value;
export const riskText = (value: string | null) => RISKS[(value ?? 'UNKNOWN') as keyof typeof RISKS] ?? 'Chưa xác định';
const REASONS: Record<string, string> = {
  RULES: 'Dấu hiệu thao tác cần xác minh', AI_RISK: 'Kết quả đánh giá cần xác minh', AI_UNAVAILABLE: 'Dùng xác minh dự phòng',
  REDIS_DEGRADED: 'Dùng xác minh dự phòng', SESSION_RISK: 'Dấu hiệu rủi ro trong phiên',
  CHAT_RISK: 'Rủi ro từ tin nhắn với người nhận',
  RISK_SCORE_HIGH: 'Điểm rủi ro cao trước khi xác nhận', RISK_SCORE_WARN: 'Điểm rủi ro cần trò chuyện với trợ lý',
};
export const reasonText = (value: string | null) => value ? REASONS[value] ?? 'Cần xác minh giao dịch' : 'Không có yêu cầu giữ lệnh';
const RECOMMENDATIONS: Record<string, string> = {
  RELEASE_OK: 'Đủ điều kiện theo khuyến nghị', CANCEL_SUGGESTED: 'Khuyến nghị huỷ', UNSURE: 'Chưa thể xác định',
};
export const recommendationText = (value: string | null) => RECOMMENDATIONS[value ?? ''] ?? 'Chưa có khuyến nghị';

export function StatusBadge({ value }: { value: string }) {
  return <span className={'review-badge review-badge--' + value.toLowerCase()}>{statusText(value)}</span>;
}
export function RiskBadge({ value }: { value: string | null }) {
  return <span className={'review-badge review-badge--risk-' + (value ?? 'UNKNOWN').toLowerCase()}>{riskText(value)}</span>;
}
export function ReadMetadata({ data }: { data: ReadTime }) {
  return <div className="review-metadata"><span>Sự kiện mới nhất đã xử lý: <strong>{data.asOf ? when(data.asOf) : 'Chưa có sự kiện'}</strong></span><span>Lần đọc dữ liệu: {when(data.generatedAt)}</span></div>;
}
export function ReviewHeading({ title, description, children, back, readOnly = true }: { title: string; description: string; children?: ReactNode; back?: string; readOnly?: boolean }) {
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => { heading.current?.focus(); }, [title]);
  return <><div className="review-eyebrow">Secure Shark Review <span>{readOnly ? 'Chỉ đọc' : 'Kiểm tra giao dịch'}</span></div>{back && <Link to={back} className="review-back"><ArrowLeft size={17} aria-hidden="true" />Quay lại danh sách</Link>}<div className="page-header review-header"><div><h1 ref={heading} tabIndex={-1} className="title review-title">{title}</h1><p className="muted">{description}</p></div>{children}</div></>;
}
export function ReviewActions({ busy, reload, pollingAvailable = true }: {
  busy: boolean; reload: () => void; pollingAvailable?: boolean;
}) {
  return <div className="review-actions"><button className="button button--primary" onClick={reload} disabled={busy}><RefreshCw size={17} aria-hidden="true" />{busy ? 'Đang cập nhật…' : 'Tải lại'}</button>{!pollingAvailable && <span className="muted review-small">Về trang đầu để tự cập nhật</span>}</div>;
}
export function Filters({ applied, onApply, lockedStatus = false }: { applied: ReviewFilters; onApply: (filters: ReviewFilters) => void; lockedStatus?: boolean }) {
  const [draft, setDraft] = useState(applied);
  const [submitted, setSubmitted] = useState(false);
  const id = useId();
  const identity = JSON.stringify(applied);
  useEffect(() => { setDraft(applied); setSubmitted(false); }, [identity]);
  const errors = submitted ? filterErrors(draft) : filterErrors(applied);
  const active = Object.values(applied).some(Boolean);
  return <form className="card filters review-filters" role="search" aria-label="Lọc lệnh chuyển" onSubmit={event => {
    event.preventDefault(); setSubmitted(true); if (Object.keys(filterErrors(draft)).length === 0) onApply(draft);
  }}>
    <div className="field"><label htmlFor={id + '-status'}>Trạng thái</label><select id={id + '-status'} disabled={lockedStatus} value={draft.status} aria-invalid={!!errors.status} aria-describedby={errors.status ? id + '-status-error' : undefined} onChange={event => setDraft({ ...draft, status: event.target.value })}><option value="">Tất cả trạng thái</option>{Object.entries(STATUSES).map(([key, label]) => <option key={key} value={key}>{label}</option>)}</select>{errors.status && <span id={id + '-status-error'} className="field__error">{errors.status}</span>}</div>
    <div className="field"><label htmlFor={id + '-risk'}>Rủi ro</label><select id={id + '-risk'} value={draft.risk} aria-invalid={!!errors.risk} aria-describedby={errors.risk ? id + '-risk-error' : undefined} onChange={event => setDraft({ ...draft, risk: event.target.value })}><option value="">Mọi mức rủi ro</option>{Object.entries(RISKS).map(([key, label]) => <option key={key} value={key}>{label}</option>)}</select>{errors.risk && <span id={id + '-risk-error'} className="field__error">{errors.risk}</span>}</div>
    {(['from', 'to'] as const).map(key => <div className="field" key={key}><label htmlFor={id + key}>{key === 'from' ? 'Từ ngày' : 'Đến hết ngày'}</label><input type="date" id={id + key} value={draft[key]} aria-invalid={!!errors[key]} aria-describedby={errors[key] ? id + key + '-error' : undefined} onChange={event => setDraft({ ...draft, [key]: event.target.value })} />{errors[key] && <span id={id + key + '-error'} className="field__error">{errors[key]}</span>}</div>)}
    <div className="review-filter-buttons"><button type="submit" className="button button--primary">Áp dụng</button>{active && <button className="button button--ghost" type="button" onClick={() => { const cleared={...EMPTY_FILTERS,...(lockedStatus?{status:'HELD'}:{})}; setDraft(cleared); onApply(cleared); }}>Xoá bộ lọc</button>}</div>
  </form>;
}
export function Loading() { return <div className="splash splash--inline" role="status"><span className="spinner" aria-hidden="true" /><span>Đang tải dữ liệu review…</span></div>; }
export function Empty({ filtered = false }: { filtered?: boolean }) {
  return <div className="empty"><span className="empty__icon"><Inbox size={28} aria-hidden="true" /></span><h2 className="empty__title">{filtered ? 'Không có lệnh khớp bộ lọc' : 'Chưa có lệnh nào để xem'}</h2><p className="muted">{filtered ? 'Thử khoảng ngày khác hoặc xoá bộ lọc.' : 'Lệnh đã được xử lý sẽ xuất hiện khi hệ thống cập nhật dữ liệu review.'}</p></div>;
}
export function ReadError({ error, retry, stale = false, reset }: { error: unknown; retry: () => void; stale?: boolean; reset?: () => void }) {
  const cursor = error instanceof ApiError && error.code === 'REVIEW_CURSOR_INVALID';
  return <div className="notice notice--danger review-error" role="alert"><div><strong>{stale ? 'Chưa cập nhật được dữ liệu mới' : 'Không tải được dữ liệu'}</strong><p>{stale ? 'Đang hiển thị dữ liệu đã tải trước đó. ' : ''}{messageFor(error)}</p></div><button className="button button--ghost" onClick={cursor && reset ? reset : retry}>{cursor && reset ? 'Về trang đầu' : 'Thử lại'}</button></div>;
}
export function Forbidden() { return <div className="card review-forbidden" role="alert"><LockKeyhole size={28} aria-hidden="true" /><h2>Không có quyền xem dữ liệu review</h2><p className="muted">Hãy đăng nhập bằng tài khoản kiểm duyệt hoặc quản trị viên được cấp quyền.</p></div>; }

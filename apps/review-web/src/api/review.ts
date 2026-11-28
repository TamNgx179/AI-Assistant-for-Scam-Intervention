import { ApiError, apiGet, apiPost } from './client';

export interface ReviewFilters { status: string; risk: string; from: string; to: string }
export interface Participant { id: string | null; username: string | null; deleted: boolean }
export interface Intervention { status: string; mode: string; recommendation: string | null; closeReason: string | null; closedAt: string | null }
export interface Summary {
  id: string; version: number; createdAt: string; amountMinor: number; status: string; lane: string;
  riskLevel: string | null; holdReason: string | null; expiresAt: string | null; releasedAt: string | null;
  sender: Participant; recipient: Participant; intervention: Intervention | null;
}
export interface ReadTime { asOf: string | null; generatedAt: string }
export interface ReviewPage extends ReadTime { items: Summary[]; total: number; nextCursor: string | null }
export interface Stats extends ReadTime { total: number; byStatus: Record<string, number>; byRisk: Record<string, number> }
export interface Detail extends ReadTime {
  appeal: Appeal | null;
  projected: Summary;
  current: { id: string; version: number; status: string; holdMode: string | null; holdReason: string | null; expiresAt: string | null; releasedAt: string | null; note: string | null };
  intervention: Intervention | null;
  transcript: { seq: number; question: string; questionSource: string; answer: string | null; answeredAt: string | null }[];
  sourceAhead: boolean;
}
export const STATUSES = { HELD: 'Đang giữ', RELEASED: 'Đã hoàn tất', CANCELLED: 'Đã huỷ', EXPIRED: 'Hết hạn' } as const;
export const RISKS = { LOW: 'Thấp', MEDIUM: 'Trung bình', HIGH: 'Cao', UNKNOWN: 'Chưa xác định' } as const;
export const EMPTY_FILTERS: ReviewFilters = { status: '', risk: '', from: '', to: '' };
function validDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(value + 'T00:00:00Z');
  return !Number.isNaN(date.getTime()) && date.toISOString().slice(0, 10) === value;
}
export function filterErrors(filters: ReviewFilters): Record<string, string> {
  const errors: Record<string, string> = {};
  if (filters.status && !Object.hasOwn(STATUSES, filters.status)) errors.status = 'Chọn trạng thái hợp lệ.';
  if (filters.risk && !Object.hasOwn(RISKS, filters.risk)) errors.risk = 'Chọn mức rủi ro hợp lệ.';
  if (filters.from && !validDate(filters.from)) errors.from = 'Chọn ngày bắt đầu hợp lệ.';
  if (filters.to && !validDate(filters.to)) errors.to = 'Chọn ngày kết thúc hợp lệ.';
  if (!errors.from && !errors.to && filters.from && filters.to && filters.from > filters.to) errors.to = 'Ngày kết thúc phải từ ngày bắt đầu trở đi.';
  return errors;
}
export function filtersFrom(params: URLSearchParams): ReviewFilters {
  return { status: params.get('status') ?? '', risk: params.get('risk') ?? '', from: params.get('from') ?? '', to: params.get('to') ?? '' };
}
export function filterSearch(filters: ReviewFilters, cursor?: string | null) {
  const params = new URLSearchParams();
  for (const key of ['status', 'risk', 'from', 'to'] as const) if (filters[key]) params.set(key, filters[key]);
  if (cursor) params.set('cursor', cursor);
  return params;
}
function apiSearch(filters: ReviewFilters, cursor?: string | null) {
  const params = new URLSearchParams();
  if (filters.status) params.set('status', filters.status);
  if (filters.risk) params.set('risk', filters.risk);
  if (filters.from) params.set('from', new Date(filters.from + 'T00:00:00+07:00').toISOString());
  if (filters.to) params.set('to', new Date(new Date(filters.to + 'T00:00:00+07:00').getTime() + 86_400_000).toISOString());
  if (cursor) params.set('cursor', cursor);
  const query = params.toString();
  return query ? '?' + query : '';
}
async function read<T>(path: string, signal?: AbortSignal) {
  const deadline = AbortSignal.timeout(10_000);
  const combined = signal ? AbortSignal.any([signal, deadline]) : deadline;
  try { return await apiGet<T>(path, combined); }
  catch (error) {
    if (deadline.aborted && !signal?.aborted) throw new ApiError(0, 'REQUEST_TIMEOUT');
    throw error;
  }
}
export const reviewApi = {
  appeals: (status: string, signal?: AbortSignal) => read<Appeal[]>('/v1/review/appeals?status=' + encodeURIComponent(status), signal),
  decideAppeal: (id: string, body: { appealId: string; expectedVersion: number; action: string; reason: string }) =>
    apiPost<Appeal>('/v1/review/transfers/' + encodeURIComponent(id) + '/appeal/decision', body),
  list: (filters: ReviewFilters, cursor?: string | null, signal?: AbortSignal) => read<ReviewPage>('/v1/review/transfers' + apiSearch(filters, cursor), signal),
  stats: (filters: ReviewFilters, signal?: AbortSignal) => read<Stats>('/v1/review/stats' + apiSearch(filters), signal),
  detail: (id: string, signal?: AbortSignal) => read<Detail>('/v1/review/transfers/' + encodeURIComponent(id), signal),
};

export interface Appeal {
  id: string; transferId: string; requesterId: string | null; reason: string; requestedAt: string;
  status: string; actorId: string | null; action: string | null; decisionReason: string | null;
  decidedAt: string | null; transferVersion: number | null; beforeStatus: string | null; afterStatus: string | null;
  approvalExpiresAt: string | null; currentStatus: string; holdExpiresAt: string | null;
}

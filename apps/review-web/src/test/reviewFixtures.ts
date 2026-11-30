import type { Detail, ReviewPage, Stats, Summary } from '../api/review';
export const stamp = '2026-11-28T10:00:00Z';
export const sample: Summary = {
  id: '11111111-1111-4111-8111-111111111111', version: 2, createdAt: stamp, amountMinor: 250000,
  status: 'HELD', lane: 'GREY', riskLevel: 'HIGH', holdReason: 'AI_RISK', expiresAt: stamp, releasedAt: null,
  sender: { id: 'sender', username: 'an', deleted: false }, recipient: { id: null, username: null, deleted: true },
  intervention: { status: 'OPEN', mode: 'AI', recommendation: null, closeReason: null, closedAt: null },
};
export const page = (items: Summary[] = [sample], extra: Partial<ReviewPage> = {}): ReviewPage => ({
  items, total: items.length, nextCursor: null, asOf: items.length ? stamp : null, generatedAt: stamp, ...extra,
});
export const detail = (extra: Partial<Detail> = {}): Detail => ({
  manualReview: {latest:null,history:[],hasMore:false},
  projected: sample,
  current: { id: sample.id, version: 2, status: 'HELD', holdMode: 'AI', holdReason: 'AI_RISK', expiresAt: stamp, releasedAt: null, note: '<script>pay()</script>' },
  intervention: sample.intervention,
  transcript: [{ seq: 1, question: '<b>Bạn có bị hối thúc?</b>', questionSource: 'AI', answer: 'Có người gọi giục tôi', answeredAt: stamp },
    { seq: 2, question: 'Bạn đã xác minh độc lập chưa?', questionSource: 'SCRIPTED', answer: null, answeredAt: null }],
  sourceAhead: false, asOf: stamp, generatedAt: stamp, ...extra,
});
export const stats: Stats = { total: 1, byStatus: { HELD: 1, RELEASED: 0, CANCELLED: 0, EXPIRED: 0 },
  byRisk: { LOW: 0, MEDIUM: 0, HIGH: 1, UNKNOWN: 0 }, asOf: stamp, generatedAt: stamp };

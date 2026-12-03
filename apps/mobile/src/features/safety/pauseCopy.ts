/** P28a, docs/spec.md rules 64–67: what the "Khoan đã" pause says. Facts only, never thresholds. */
export type PauseReason =
  | 'CALL_ACTIVE'
  | 'NEW_RECIPIENT'
  | 'DRAINS_BALANCE'
  | 'LARGE_AMOUNT'
  | 'ACCOUNT_PASTED'
  | 'CHAT_RISK'
  | 'UNUSUAL_ACTIVITY';

export type PauseAnswer = 'YES' | 'NO' | 'SKIPPED';

export interface PauseCheck {
  reasons: string[];
  question: { id: string; text: string } | null;
}

/** "Vẫn chuyển" unlocks after this many seconds (owner's choice at CP1: 15 s). */
export const PAUSE_LOCK_SECONDS = 15;

export const PAUSE_TITLE = 'Khoan đã, kiểm tra nhanh';

const REASONS: Record<PauseReason, string> = {
  CALL_ACTIVE: 'Bạn đang trong cuộc gọi.',
  NEW_RECIPIENT: 'Đây là người nhận mới, bạn chưa từng chuyển tiền cho họ.',
  DRAINS_BALANCE: 'Số tiền gần bằng toàn bộ số dư trong ví.',
  LARGE_AMOUNT: 'Số tiền lớn hơn nhiều so với các lần chuyển trước của bạn.',
  ACCOUNT_PASTED: 'Số tài khoản được dán từ nơi khác.',
  CHAT_RISK: 'Cuộc trò chuyện với người nhận có dấu hiệu đáng ngờ.',
  UNUSUAL_ACTIVITY: 'Có dấu hiệu bất thường trong lúc bạn thao tác.',
};

/** Unknown ids (a newer server) are skipped; an empty list falls back to the generic line. */
export function reasonLines(ids: string[]): string[] {
  const lines = ids.map((id) => REASONS[id as PauseReason]).filter((line): line is string => !!line);
  return lines.length ? lines : [REASONS.UNUSUAL_ACTIVITY];
}

export const FALLBACK_QUESTION = { id: 'GUIDED', text: 'Có ai đang hướng dẫn hoặc hối thúc bạn thực hiện giao dịch này không?' };

/** Shown after "Có". */
export function guidanceFor(questionId: string): string {
  return questionId === 'CALL_GUIDANCE'
    ? 'Hãy cúp máy ngay. Công an, ngân hàng không bao giờ yêu cầu bạn chuyển tiền qua điện thoại.'
    : 'Hãy dừng lại. Đừng chuyển tiền theo hướng dẫn của người khác khi bạn chưa tự kiểm tra với người thân hoặc ngân hàng.';
}

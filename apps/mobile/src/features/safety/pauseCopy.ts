/** P28a, docs/spec.md rules 64–67: what the "Khoan đã" pause says. Facts only, never thresholds. */
export type PauseReason =
  | 'CALL_ACTIVE'
  | 'NEW_RECIPIENT'
  | 'DRAINS_BALANCE'
  | 'LARGE_AMOUNT'
  | 'ACCOUNT_PASTED'
  | 'CHAT_RISK'
  | 'UNUSUAL_ACTIVITY'
  // P29 risk-score codes (docs/spec.md rule 73).
  | 'SENSITIVE_IN_CALL'
  | 'SCREEN_SHARED'
  | 'LARGE_SHARE'
  | 'RAPID_NEW_PAYEES'
  | 'APP_SWITCHING'
  | 'AMOUNT_EDITS'
  | 'HESITATION';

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
  SENSITIVE_IN_CALL: 'Bạn vừa mở số dư hoặc mã QR trong lúc đang gọi.',
  SCREEN_SHARED: 'Màn hình của bạn vừa được chia sẻ trong lúc dùng ứng dụng.',
  LARGE_SHARE: 'Số tiền chiếm phần lớn số dư trong ví.',
  RAPID_NEW_PAYEES: 'Bạn vừa chuyển cho nhiều người nhận mới trong thời gian ngắn.',
  APP_SWITCHING: 'Bạn chuyển qua lại giữa các ứng dụng nhiều lần.',
  AMOUNT_EDITS: 'Số tiền được sửa nhiều lần.',
  HESITATION: 'Bạn đã cân nhắc khá lâu ở bước xác nhận.',
};

/** P29: the warning before the assistant's check (WARN / HIGH). Calm, no blame, no numbers. */
export const WARNING_TITLE = 'Khoan đã, kiểm tra nhanh 30 giây';
export const WARNING_LEAD = 'Trợ lý an toàn sẽ hỏi bạn 3 câu ngắn trước khi chuyển.';
export const WARNING_SAFE = 'Chưa có tiền nào được chuyển.';
export const CANCELLED_TOAST = 'Đã huỷ lệnh. Không có tiền nào được chuyển.';

/** P29 addendum: the reasons as short icon rows on the warning (plain words, never codes). */
export const REASON_SHORT: Record<string, string> = {
  CALL_ACTIVE: 'Bạn đang trong cuộc gọi',
  NEW_RECIPIENT: 'Người nhận lần đầu',
  SCREEN_SHARED: 'Màn hình vừa được chia sẻ',
  DRAINS_BALANCE: 'Gần hết số dư',
  LARGE_SHARE: 'Phần lớn số dư',
  SENSITIVE_IN_CALL: 'Mở số dư hoặc mã QR khi đang gọi',
  RAPID_NEW_PAYEES: 'Nhiều người nhận mới trong thời gian ngắn',
  APP_SWITCHING: 'Chuyển qua lại giữa các ứng dụng',
  AMOUNT_EDITS: 'Sửa số tiền nhiều lần',
  HESITATION: 'Cân nhắc lâu ở bước xác nhận',
  ACCOUNT_PASTED: 'Số tài khoản được dán từ nơi khác',
};

/** P29 addendum: the verdict cards of the check. */
export const VERDICT_COPY = {
  RED_FLAG: {
    title: 'Đây là dấu hiệu lừa đảo thường gặp',
    steps: ['Cúp máy ngay.', 'Tự gọi lại số chính thức mà bạn tự tra.'],
  },
  UNSURE: {
    title: 'Bạn chưa chắc lắm',
    steps: ['Hãy tự gọi lại người nhận bằng số bạn đã lưu sẵn trước khi chuyển.'],
  },
  OK: {
    title: 'Cảm ơn bạn',
    steps: ['Nhớ luôn tự gọi lại người nhận khi có yêu cầu chuyển tiền.'],
  },
} as const;
export const HELD_NOTE = 'Lệnh sẽ được tạm giữ để kiểm tra.';
/** Seconds before "Vẫn chuyển" (red flag, unsure) or "Tiếp tục chuyển" (ok) can be pressed. */
export const VERDICT_LOCK_SECONDS = { RED_FLAG: 15, UNSURE: 15, OK: 5 } as const;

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

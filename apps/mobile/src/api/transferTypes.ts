export interface TransferSignals {
  msFromOpenToConfirm: number; accountPasted: boolean; backgroundCount: number; confirmAttempts: number;
  /** P28a: null or absent = unknown, never counted as a risk. */
  callActive?: boolean | null; screenCaptured?: boolean | null;
  /**
   * P29 risk-score signals (docs/spec.md rule 72); absent or null = unknown, counted as 0.
   * amountEdits: corrections of the amount; confirmDwellMs: time on the review screen before
   * "Chuyển tiền"; backtracks: back from review to amount; screenSharedEarlier: sharing happened
   * earlier in this app session; sensitiveInCall: balance, receive QR or account number opened in a call.
   */
  amountEdits?: number; confirmDwellMs?: number; backtracks?: number;
  screenSharedEarlier?: boolean | null; sensitiveInCall?: boolean | null;
}
export interface Transfer {
  id: string; direction: 'IN' | 'OUT'; status: 'HELD' | 'RELEASED' | 'CANCELLED' | 'EXPIRED';
  amountMinor: number; note?: string | null; version: number; createdAt: string; releasedAt?: string | null;
  counterparty: { accountNumber: string | null; username: string | null; avatarUrl: string | null };
  balanceMinor?: number;
  hold?: { reason: string; mode: string; firstQuestion: string; expiresAt: string };
  intervention?: { status: string; mode: string; turn?: { seq: number; question: string };
    recommendation?: string; canRelease: boolean; releasableAt?: string;
    /** P21: answered turns of the sender's own dialogue, oldest first (missing on older replies). */
    turns?: { seq: number; question: string; answer: string }[] };
}
export interface TransferIntent {
  owner: string; key: string; recipient: string; amountMinor: number; note: string;
  signals: TransferSignals; sessionId?: string; createdAt: number;
  /** P28a: set when the user confirmed after the "Khoan đã" pause. */
  pauseAnswer?: 'YES' | 'NO' | 'SKIPPED';
  /** P29: the WARN / HIGH precheck whose assistant chat came before the PIN (used once by the server). */
  precheckId?: string;
}
/** P28a: POST /v1/transfers/precheck. */
export interface TransferPrecheck {
  pause: boolean; reasons: string[]; question: { id: string; text: string } | null;
  /** P29 (missing from an older server): the risk score level, its value and at most two reason codes. */
  level?: 'NONE' | 'WARN' | 'HIGH'; score?: number; topReasons?: string[]; precheckId?: string | null;
}
/** P29 addendum: the assistant's check (POST /v1/transfers/precheck/{id}/assistant). */
export type CheckAnswer = 'YES' | 'NO' | 'UNSURE';
export type CheckVerdict = 'RED_FLAG' | 'UNSURE' | 'OK';
export interface CheckQuestion { id: string; text: string; number: number; total: number }
/** answer: greeting or short bridge (may be empty); question null and verdict set once finished. source: PRESET, LLM, FALLBACK or PLATFORM. */
export interface PrecheckChatReply {
  answer: string; question: CheckQuestion | null; verdict: CheckVerdict | null; answered: number; source: string; fallback: boolean;
}
export interface BehaviourEvent { type: string; atMs: number; values?: Record<string, number> }
export interface SessionRisk { level: string; interrupt: boolean; firstQuestion?: string; seq?: number; scoredAt?: string }
export interface SessionBatch { accepted: boolean; risk: SessionRisk }

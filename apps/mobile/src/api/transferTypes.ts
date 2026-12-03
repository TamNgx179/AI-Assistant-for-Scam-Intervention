export interface TransferSignals {
  msFromOpenToConfirm: number; accountPasted: boolean; backgroundCount: number; confirmAttempts: number;
  /** P28a: null or absent = unknown, never counted as a risk. */
  callActive?: boolean | null; screenCaptured?: boolean | null;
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
}
/** P28a: POST /v1/transfers/precheck. */
export interface TransferPrecheck { pause: boolean; reasons: string[]; question: { id: string; text: string } | null }
export interface BehaviourEvent { type: string; atMs: number; values?: Record<string, number> }
export interface SessionRisk { level: string; interrupt: boolean; firstQuestion?: string; seq?: number; scoredAt?: string }
export interface SessionBatch { accepted: boolean; risk: SessionRisk }

# Review console

P16 exposes read-only review data to REVIEWER and ADMIN, plus ADMIN commands for held transfers. The web console uses the existing Secure Shark design; the MoMo mobile reference belongs to P17.

## Usage

Run the API, then the worker so transfer events update the projection. Start the web console using the README commands and sign in with the configured staff account.

- **Lệnh chuyển**: apply status, risk and Vietnamese calendar-day filters. Open a transaction, return with the same filters and cursor, or continue to the next page.
- **Chi tiết**: compare projected and current status, inspect the original transfer note and up to six persisted verification turns. Only completed answers are shown. Recommendations do not establish fraud with certainty.
- **Lệnh đang giữ**: inspect HELD transfers proactively and open the original case. ADMIN may grant sender PIN confirmation or cancel with an audited reason.
- **Thống kê**: use the same filters for totals and separate status/risk breakdowns. UNKNOWN means missing risk, not low risk.

Eligible views refresh automatically every 15 seconds while active. There is no opt-in checkbox; Reload requests an immediate update. Cursor pages do not poll; refresh returns to the first page. A failed background refresh preserves prior data with a warning. Logout/session change clears private queries.

## API

All routes require a valid staff bearer token:

| GET route | Inputs | Result |
| --- | --- | --- |
| /v1/review/transfers | status, risk, from, to, limit, cursor | items, total, nextCursor, asOf, generatedAt |
| /v1/review/transfers/{id} | canonical UUID | projected, current, intervention, transcript, sourceAhead, asOf, generatedAt, manualReview |
| /v1/review/stats | status, risk, from, to | total, byStatus, byRisk, asOf, generatedAt |

Status: HELD, RELEASED, CANCELLED, EXPIRED. Risk: LOW, MEDIUM, HIGH, UNKNOWN. Timestamps require an offset: inclusive from, exclusive to. The web converts selected dates using Asia/Ho_Chi_Minh. List limit defaults to 25 and allows 1–100. Cursor binds creation time/UUID to the normalized filters and limit; changing them requires a new first page.

Each response uses a read-only REPEATABLE READ transaction with a three-second transaction deadline and two-second statement timeout. Pagination is consistent within each response; separate requests can observe newer data. Successful reads send Cache-Control: no-store.

Business list/statistics fields come from review_transfer_view. Participant labels use a bounded batch of current account metadata. Detail requires projection membership before reading explicit safe source fields through TransferReviewDetails, without mutation row locks.

asOf is the latest processed projection event globally, or null for an empty projection. generatedAt is the response read time. These timestamps alone do not indicate worker health. sourceAhead means current source state differs from the projection, including intervention closure at the same transfer version.

No claim tokens, password/PIN fields, signals, cached AI result JSON, email, full account number or wallet balance are returned. Reads do not call AI, move funds or mutate domain state. AI runtime, models and prompts remain owned by the two AI teammates.

## Runtime and limitations

API profile owns these endpoints; the worker exposes none. Existing same-origin authentication and REVIEW_BASE_PATH configuration remain in effect. The browser has a ten-second review deadline and at most one transient-error retry. There is no CSV export, direct admin release, refund of completed transfers, backfill or production scaling claim in P16.

Verification questions and demo conversation text must use natural Vietnamese with diacritics. Persist and render AI output verbatim; the AI service team owns language quality. The review console must not rewrite past answers or add guessed diacritics.

## Proactive admin review of held transfers
Open **Lệnh đang giữ** at /held. This is the existing projected transfer list locked to HELD, with risk/date filters and cursor pagination. It can lag source state; detail re-reads the source and commands revalidate under the transfer lock. No customer report is required. The old /appeals browser route redirects here.

ADMIN POST /v1/review/transfers/{id}/decisions takes commandId (UUID), expectedVersion, expectedDecisionId (latest decision UUID or null), action and reason (10–500 trimmed characters).
- APPROVE permits sender confirmation with their own PIN within min(5 minutes, original hold expiry). Admin approval itself moves no money and preserves original AI output.
- CANCEL ends an unexpired HELD transfer, closes its intervention and publishes ADMIN_REVIEW provenance atomically. HELD has not debited the wallet, so this is cancellation without a refund.
- Final/expired transfers cannot be revived or edited. Leaving a case untouched keeps normal verification and expiry rules.
- Sender release still enforces owner, PIN, transfer version, original expiry, recipient availability, sufficient balance and exactly-once ledger entries.
- Same commandId plus identical actor/body replays safely even after state changes. Reusing a commandId with another body conflicts. expectedDecisionId protects against a competing admin at the same transfer version.
- Each new decision appends history. A fresh review may renew a confirmation window while the original hold is still valid; original expiry never extends. Detail returns the latest decision plus at most 20 recent entries and hasMore.
- Mutation requests are never retried automatically. An explicit unchanged retry reuses the exact captured command, including after a background refresh. Editing creates a new command. Conflicts require review and confirmation again.

V14 imports previous V13 decisions into the new history with LEGACY provenance and preserves original records, actor deletion behavior and approval deadlines. Old pending request records remain historical, with no active submission workflow. Old customer appeal GET/POST and old staff appeal decision/list APIs are removed. Mobile Part17 must use normal held-transfer status/canRelease and sender PIN confirmation, without adding a customer appeal submission.

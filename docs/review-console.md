# Review console

P16 exposes read-only review data to REVIEWER and ADMIN. The web console uses the existing Secure Shark design; the MoMo mobile reference belongs to P17.

## Usage

Run the API, then the worker so transfer events update the projection. Start the web console using the README commands and sign in with the configured staff account.

- **Lệnh chuyển**: apply status, risk and Vietnamese calendar-day filters. Open a transaction, return with the same filters and cursor, or continue to the next page.
- **Chi tiết**: compare projected and current status, inspect the original transfer note and up to six persisted verification turns. Only completed answers are shown. Recommendations do not establish fraud with certainty.
- **Thống kê**: use the same filters for totals and separate status/risk breakdowns. UNKNOWN means missing risk, not low risk.

Eligible views refresh automatically every 15 seconds while active. There is no opt-in checkbox; Reload requests an immediate update. Cursor pages do not poll; refresh returns to the first page. A failed background refresh preserves prior data with a warning. Logout/session change clears private queries.

## API

All routes require a valid staff bearer token:

| GET route | Inputs | Result |
| --- | --- | --- |
| /v1/review/transfers | status, risk, from, to, limit, cursor | items, total, nextCursor, asOf, generatedAt |
| /v1/review/transfers/{id} | canonical UUID | projected, current, intervention, transcript, sourceAhead, asOf, generatedAt |
| /v1/review/stats | status, risk, from, to | total, byStatus, byRisk, asOf, generatedAt |

Status: HELD, RELEASED, CANCELLED, EXPIRED. Risk: LOW, MEDIUM, HIGH, UNKNOWN. Timestamps require an offset: inclusive from, exclusive to. The web converts selected dates using Asia/Ho_Chi_Minh. List limit defaults to 25 and allows 1–100. Cursor binds creation time/UUID to the normalized filters and limit; changing them requires a new first page.

Each response uses a read-only REPEATABLE READ transaction with a three-second transaction deadline and two-second statement timeout. Pagination is consistent within each response; separate requests can observe newer data. Successful reads send Cache-Control: no-store.

Business list/statistics fields come from review_transfer_view. Participant labels use a bounded batch of current account metadata. Detail requires projection membership before reading explicit safe source fields through TransferReviewDetails, without mutation row locks.

asOf is the latest processed projection event globally, or null for an empty projection. generatedAt is the response read time. These timestamps alone do not indicate worker health. sourceAhead means current source state differs from the projection, including intervention closure at the same transfer version.

No claim tokens, password/PIN fields, signals, cached AI result JSON, email, full account number or wallet balance are returned. Reads do not call AI, move funds or mutate domain state. AI runtime, models and prompts remain owned by the two AI teammates.

## Runtime and limitations

API profile owns these endpoints; the worker exposes none. Existing same-origin authentication and REVIEW_BASE_PATH configuration remain in effect. The browser has a ten-second review deadline and at most one transient-error retry. There is no CSV export, manual release/cancel, case adjudication, backfill or production scaling claim in P16.

Verification questions and demo conversation text must use natural Vietnamese with diacritics. Persist and render AI output verbatim; the AI service team owns language quality. The review console must not rewrite past answers or add guessed diacritics.

## Customer appeals and admin decisions
The appeal extension supersedes the read-only description for the following commands only. Review GET routes remain read-only.
Sender GET/POST /v1/transfers/{id}/appeal reads/submits one complaint per transfer with reason10–500 characters, only while HELD and unexpired. Identical replay returns the existing request.
Staff GET /v1/review/appeals?status=PENDING or RESOLVED&limit=50 lists oldest first (1–100 rows). Open /appeals in the web console.
ADMIN POST /v1/review/transfers/{id}/appeal/decision takes appealId,expectedVersion,action,reason. Actions:
- APPROVE permits the sender to confirm with their own PIN within min(5 minutes, original hold expiry); no money is moved by the admin.
- CANCEL ends the held transfer without debit and closes its dialogue, publishing ADMIN_REVIEW provenance.
- REJECT records a customer-visible response; normal verification/expiry rules still apply. This can resolve a complaint after a transfer becomes final.
Decisions are insert-only through this API, with one decision per complaint. Audit stores actor,reason,time,transfer version and before/after statuses. AI risk/recommendation/transcript are not rewritten.
Concurrent commands lock the same parent transfer. Identical decision retry by the same admin replays; changed or competing decisions conflict. An approval cannot renew a terminal/expired hold and is invalid after transfer version changes.
Sender response omits staff identity; the reason is explicitly customer-visible. Customer request/status controls will be integrated into mobile Part17 using these endpoints.

-- P29 (docs/spec.md rules 74-77): a WARN or HIGH precheck and its check with the assistant. The server's
-- own record of the check: owned by one user, for one recipient and amount, valid for a short time and
-- used by at most one transfer. messages: the questions asked, their red-flag answer and the user's
-- answers (masked); exchanges: questions answered; verdict: RED_FLAG / UNSURE / OK once all were
-- answered. No PII: reason codes and masked text only.
CREATE TABLE transfer_precheck (
    id            UUID         PRIMARY KEY,
    user_id       UUID         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    recipient_id  UUID         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    amount_minor  BIGINT       NOT NULL,
    level         VARCHAR(8)   NOT NULL,
    score         NUMERIC(6,4) NOT NULL,
    signals       TEXT         NOT NULL,
    top_reasons   TEXT         NOT NULL,
    messages      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    exchanges     INT          NOT NULL DEFAULT 0,
    verdict       VARCHAR(12),
    created_at    TIMESTAMPTZ  NOT NULL,
    expires_at    TIMESTAMPTZ  NOT NULL,
    used_at       TIMESTAMPTZ,
    used_by       UUID,
    CONSTRAINT ck_precheck_level CHECK (level IN ('WARN', 'HIGH')),
    CONSTRAINT ck_precheck_exchanges CHECK (exchanges >= 0),
    CONSTRAINT ck_precheck_verdict CHECK (verdict IS NULL OR verdict IN ('RED_FLAG', 'UNSURE', 'OK'))
);
CREATE INDEX ix_precheck_user ON transfer_precheck (user_id, created_at DESC);

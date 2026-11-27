-- P12: transfers between wallet users and the double-entry ledger. app_user.balance_minor already
-- has CHECK (balance_minor >= 0) from V2, so no ledger write can ever leave a negative balance.

CREATE TABLE transfer (
    id                       UUID         PRIMARY KEY,
    -- SET NULL keeps the transfer (and its ledger) for reconciliation when an account is deleted.
    user_id                  UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    recipient_id             UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    recipient_account_number VARCHAR(10)  NOT NULL,
    amount_minor             BIGINT       NOT NULL,
    note                     VARCHAR(140),
    status                   VARCHAR(16)  NOT NULL,
    lane                     VARCHAR(8)   NOT NULL,
    risk_level               VARCHAR(8),
    hold_reason              VARCHAR(24),
    hold_mode                VARCHAR(16),
    first_question           VARCHAR(500),
    signals                  JSONB        NOT NULL,
    idempotency_key          UUID         NOT NULL,
    request_hash             VARCHAR(64)  NOT NULL,
    expires_at               TIMESTAMPTZ,
    version                  BIGINT       NOT NULL DEFAULT 0,
    created_at               TIMESTAMPTZ  NOT NULL,
    decided_at               TIMESTAMPTZ,
    released_at              TIMESTAMPTZ,
    CONSTRAINT uq_transfer_idempotency UNIQUE (user_id, idempotency_key),
    CONSTRAINT ck_transfer_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_transfer_not_self CHECK (user_id <> recipient_id),
    CONSTRAINT ck_transfer_status CHECK (status IN ('ASSESSING', 'HELD', 'RELEASED', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT ck_transfer_lane CHECK (lane IN ('GREEN', 'GREY', 'RED')),
    CONSTRAINT ck_transfer_risk CHECK (risk_level IS NULL OR risk_level IN ('LOW', 'MEDIUM', 'HIGH')),
    CONSTRAINT ck_transfer_hold_mode CHECK (hold_mode IS NULL OR hold_mode IN ('AI', 'SCRIPTED')),
    CONSTRAINT ck_transfer_held CHECK (status <> 'HELD' OR (hold_reason IS NOT NULL AND hold_mode IS NOT NULL
        AND first_question IS NOT NULL AND expires_at IS NOT NULL)),
    CONSTRAINT ck_transfer_released CHECK ((status = 'RELEASED') = (released_at IS NOT NULL)),
    CONSTRAINT ck_transfer_account_number CHECK (recipient_account_number ~ '^[1-9][0-9]{9}$')
);

CREATE INDEX ix_transfer_user_created ON transfer (user_id, created_at DESC, id DESC);
CREATE INDEX ix_transfer_recipient_created ON transfer (recipient_id, created_at DESC, id DESC) WHERE status = 'RELEASED';
CREATE INDEX ix_transfer_status_expires ON transfer (status, expires_at);
-- "Familiar recipient" and the baseline read only released transfers of the sender.
CREATE INDEX ix_transfer_released_pair ON transfer (user_id, recipient_id) WHERE status = 'RELEASED';
CREATE INDEX ix_transfer_released_recent ON transfer (user_id, released_at DESC) WHERE status = 'RELEASED';

-- One debit and one credit per released transfer, never more.
CREATE TABLE ledger_entry (
    id            BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id   UUID        NOT NULL REFERENCES transfer (id),
    user_id       UUID        REFERENCES app_user (id) ON DELETE SET NULL,
    direction     VARCHAR(6)  NOT NULL,
    amount_minor  BIGINT      NOT NULL,
    balance_after BIGINT      NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_ledger_entry_transfer_direction UNIQUE (transfer_id, direction),
    CONSTRAINT ck_ledger_entry_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ck_ledger_entry_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_ledger_entry_balance CHECK (balance_after >= 0)
);

CREATE INDEX ix_ledger_entry_user ON ledger_entry (user_id, created_at DESC);

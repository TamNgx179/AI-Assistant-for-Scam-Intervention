-- P18: 1-1 chat between wallet users, consent-gated scam analysis of recent text, block and report.

-- One conversation per pair of users, stored with the smaller id first so either side finds the
-- same row. A deleted account leaves NULL in its slot: the other member keeps the history but can
-- no longer send (docs/spec.md, P18).
CREATE TABLE conversation (
    id             UUID         PRIMARY KEY,
    user_low       UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    user_high      UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    last_seq       BIGINT       NOT NULL DEFAULT 0,
    low_read_seq   BIGINT       NOT NULL DEFAULT 0,
    high_read_seq  BIGINT       NOT NULL DEFAULT 0,
    last_message_at TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_conversation_order CHECK (user_low IS NULL OR user_high IS NULL OR user_low < user_high),
    CONSTRAINT uq_conversation_pair UNIQUE (user_low, user_high)
);

CREATE INDEX ix_conversation_low ON conversation (user_low, last_message_at DESC);
CREATE INDEX ix_conversation_high ON conversation (user_high, last_message_at DESC);

-- Messages are numbered per conversation (seq) under the conversation row lock, so paging and read
-- marks are plain integers. A retry with the same client_message_id returns the first message.
CREATE TABLE chat_message (
    id                UUID         PRIMARY KEY,
    conversation_id   UUID         NOT NULL REFERENCES conversation (id) ON DELETE CASCADE,
    seq               BIGINT       NOT NULL,
    sender_id         UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    kind              VARCHAR(8)   NOT NULL,
    body              VARCHAR(1000),
    client_message_id UUID         NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_chat_message_seq UNIQUE (conversation_id, seq),
    CONSTRAINT uq_chat_message_client UNIQUE (conversation_id, sender_id, client_message_id),
    CONSTRAINT ck_chat_message_kind CHECK (kind IN ('TEXT', 'IMAGE')),
    CONSTRAINT ck_chat_message_body CHECK ((kind = 'TEXT' AND body IS NOT NULL) OR (kind = 'IMAGE' AND body IS NULL))
);

-- Re-encoded JPEG of an IMAGE message (no metadata from the upload survives).
CREATE TABLE chat_image (
    message_id UUID  PRIMARY KEY REFERENCES chat_message (id) ON DELETE CASCADE,
    image      BYTEA NOT NULL,
    width      INT   NOT NULL,
    height     INT   NOT NULL
);

-- Latest analysis result for the member it protects. Failed analyses never write here.
CREATE TABLE chat_risk (
    conversation_id   UUID        NOT NULL REFERENCES conversation (id) ON DELETE CASCADE,
    protected_user_id UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    level             VARCHAR(8)  NOT NULL,
    analyzed_seq      BIGINT      NOT NULL,
    analyzed_at       TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (conversation_id, protected_user_id),
    CONSTRAINT ck_chat_risk_level CHECK (level IN ('LOW', 'MEDIUM', 'HIGH'))
);

-- Scan preference: on by default, but nothing is analyzed until the user has seen the notice.
CREATE TABLE chat_settings (
    user_id        UUID        PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    scan_enabled   BOOLEAN     NOT NULL DEFAULT TRUE,
    notice_seen_at TIMESTAMPTZ,
    updated_at     TIMESTAMPTZ NOT NULL
);

CREATE TABLE chat_block (
    blocker_id UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    blocked_id UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT ck_chat_block_not_self CHECK (blocker_id <> blocked_id)
);

CREATE TABLE chat_report (
    id              UUID         PRIMARY KEY,
    reporter_id     UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    reported_id     UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    conversation_id UUID         REFERENCES conversation (id) ON DELETE SET NULL,
    message_id      UUID         REFERENCES chat_message (id) ON DELETE SET NULL,
    reason          VARCHAR(500) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL
);

CREATE INDEX ix_chat_report_created ON chat_report (created_at DESC);

-- Feature switches for the review console (on by default like the others).
INSERT INTO feature_flag (flag_key, enabled, updated_at) VALUES
    ('CHAT', TRUE, now()),
    ('CHAT_SCAN', TRUE, now())
ON CONFLICT (flag_key) DO NOTHING;

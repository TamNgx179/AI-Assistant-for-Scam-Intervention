-- Accounts and refresh tokens (P4). Login lockout lives in Redis, keyed by a hash of the phone
-- number, so it behaves the same for unknown numbers and does not reveal which ones exist.

CREATE TABLE app_user (
    id             UUID         PRIMARY KEY,
    phone_e164     VARCHAR(16)  NOT NULL,
    password_hash  VARCHAR(100) NOT NULL,
    display_name   VARCHAR(80)  NOT NULL,
    role           VARCHAR(16)  NOT NULL,
    balance_minor  BIGINT       NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    updated_at     TIMESTAMPTZ  NOT NULL,
    version        BIGINT       NOT NULL,
    CONSTRAINT uq_app_user_phone UNIQUE (phone_e164),
    CONSTRAINT ck_app_user_phone CHECK (phone_e164 ~ '^\+[1-9][0-9]{6,14}$'),
    CONSTRAINT ck_app_user_role CHECK (role IN ('USER', 'REVIEWER')),
    CONSTRAINT ck_app_user_balance CHECK (balance_minor >= 0),
    CONSTRAINT ck_app_user_display_name CHECK (char_length(display_name) BETWEEN 1 AND 80)
);

-- Only the SHA-256 of a refresh token is stored. Tokens of one login form a family; reusing a
-- rotated token revokes the whole family.
CREATE TABLE refresh_token (
    id             UUID         PRIMARY KEY,
    user_id        UUID         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    family_id      UUID         NOT NULL,
    token_hash     VARCHAR(64)  NOT NULL,
    expires_at     TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    rotated_at     TIMESTAMPTZ,
    replaced_by    UUID,
    revoked_at     TIMESTAMPTZ,
    revoke_reason  VARCHAR(32),
    CONSTRAINT uq_refresh_token_hash UNIQUE (token_hash),
    CONSTRAINT ck_refresh_token_hash CHECK (token_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX ix_refresh_token_family ON refresh_token (family_id);
CREATE INDEX ix_refresh_token_user ON refresh_token (user_id);

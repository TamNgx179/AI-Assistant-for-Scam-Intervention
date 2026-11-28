-- P4c: accounts move from phone numbers to email + password and Google sign-in.
-- Only development / test accounts existed (no release yet), so they are removed rather than
-- migrated: a phone-only row cannot satisfy the new NOT NULL email.
DELETE FROM refresh_token;
DELETE FROM app_user;

ALTER TABLE app_user DROP CONSTRAINT uq_app_user_phone;
ALTER TABLE app_user DROP CONSTRAINT ck_app_user_phone;
ALTER TABLE app_user DROP COLUMN phone_e164;

ALTER TABLE app_user ADD COLUMN email VARCHAR(254) NOT NULL;
-- Set once the owner proved the address (password reset by email OTP, Google, reviewer seed).
ALTER TABLE app_user ADD COLUMN email_verified_at TIMESTAMPTZ;
-- Google account id ("sub"); null until the account signs in with Google.
ALTER TABLE app_user ADD COLUMN google_sub VARCHAR(255);
-- Google-only accounts have no password until they set one through password reset.
ALTER TABLE app_user ALTER COLUMN password_hash DROP NOT NULL;

ALTER TABLE app_user ADD CONSTRAINT uq_app_user_email UNIQUE (email);
ALTER TABLE app_user ADD CONSTRAINT uq_app_user_google_sub UNIQUE (google_sub);
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_email
    CHECK (email = lower(email) AND char_length(email) <= 254 AND email ~ '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$');
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_credential
    CHECK (password_hash IS NOT NULL OR google_sub IS NOT NULL);

-- Password-reset codes: only an HMAC of the code is stored.
CREATE TABLE email_otp (
    id           UUID         PRIMARY KEY,
    email        VARCHAR(254) NOT NULL,
    purpose      VARCHAR(16)  NOT NULL,
    code_hash    VARCHAR(64)  NOT NULL,
    expires_at   TIMESTAMPTZ  NOT NULL,
    attempts     INTEGER      NOT NULL DEFAULT 0,
    consumed_at  TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_email_otp_purpose CHECK (purpose IN ('RESET')),
    CONSTRAINT ck_email_otp_hash CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_email_otp_attempts CHECK (attempts >= 0)
);
CREATE INDEX ix_email_otp_lookup ON email_otp (email, purpose, created_at DESC);

-- One-time nonces for Google sign-in (stored in PostgreSQL so it works without Redis).
CREATE TABLE oauth_challenge (
    id           UUID         PRIMARY KEY,
    nonce_hash   VARCHAR(64)  NOT NULL,
    expires_at   TIMESTAMPTZ  NOT NULL,
    consumed_at  TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_oauth_challenge_hash CHECK (nonce_hash ~ '^[0-9a-f]{64}$')
);

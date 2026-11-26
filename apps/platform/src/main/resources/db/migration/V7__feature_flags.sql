-- P10: ADMIN role and feature flags for mobile features, switched from the review console.

ALTER TABLE app_user DROP CONSTRAINT ck_app_user_role;
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_role CHECK (role IN ('USER', 'REVIEWER', 'ADMIN'));

-- One row per flag. The list of flags lives in code (enum Feature); a key missing here uses the
-- enum default, a key here that the code no longer knows is ignored.
CREATE TABLE feature_flag (
    flag_key   VARCHAR(40) PRIMARY KEY,
    enabled    BOOLEAN     NOT NULL,
    version    BIGINT      NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL,
    updated_by UUID        REFERENCES app_user (id) ON DELETE SET NULL,
    CONSTRAINT ck_feature_flag_key CHECK (flag_key ~ '^[A-Z][A-Z0-9_]{1,39}$')
);

-- Every change, written in the same transaction as the flag. The email is copied so the history
-- stays readable after the admin account is deleted.
CREATE TABLE feature_flag_change (
    id          UUID         PRIMARY KEY,
    flag_key    VARCHAR(40)  NOT NULL,
    enabled     BOOLEAN      NOT NULL,
    reason      VARCHAR(200) NOT NULL,
    actor_id    UUID         REFERENCES app_user (id) ON DELETE SET NULL,
    actor_email VARCHAR(254) NOT NULL,
    changed_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_feature_flag_change_reason CHECK (char_length(reason) BETWEEN 3 AND 200)
);

CREATE INDEX ix_feature_flag_change_time ON feature_flag_change (changed_at DESC);

INSERT INTO feature_flag (flag_key, enabled, updated_at) VALUES
    ('REGISTRATION', TRUE, now()),
    ('GOOGLE_SIGN_IN', TRUE, now()),
    ('RECIPIENT_SEARCH', TRUE, now()),
    ('QR_SCAN', TRUE, now()),
    ('AVATAR_UPLOAD', TRUE, now()),
    ('USERNAME_CHANGE', TRUE, now()),
    ('PUSH_NOTIFICATIONS', TRUE, now());

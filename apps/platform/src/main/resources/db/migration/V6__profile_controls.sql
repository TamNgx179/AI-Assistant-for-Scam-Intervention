-- P9: no display name, controlled username changes, avatars and account deletion.

-- People are shown by @username only.
ALTER TABLE app_user DROP CONSTRAINT ck_app_user_display_name;
ALTER TABLE app_user DROP COLUMN display_name;

-- Last time the username was CHANGED (the first choice does not count); one change per 30 days.
ALTER TABLE app_user ADD COLUMN username_changed_at TIMESTAMPTZ;
-- Set while the user has an avatar; also its cache version.
ALTER TABLE app_user ADD COLUMN avatar_updated_at TIMESTAMPTZ;

-- A name given up (renamed or account deleted) stays blocked for everyone else until released_at,
-- so nobody can pose as its previous owner. user_id is the previous owner (null after deletion);
-- only that user may take the name back. No FK: the row must outlive a deleted account.
CREATE TABLE username_hold (
    username     VARCHAR(30)  PRIMARY KEY,
    user_id      UUID,
    released_at  TIMESTAMPTZ  NOT NULL
);

-- Account numbers of deleted accounts are never issued again.
CREATE TABLE retired_account_number (
    account_number VARCHAR(10)  PRIMARY KEY,
    retired_at     TIMESTAMPTZ  NOT NULL
);

-- 256x256 JPEG re-encoded by the server (no metadata). Removed with the account.
CREATE TABLE user_avatar (
    user_id     UUID         PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    image       BYTEA        NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_user_avatar_size CHECK (octet_length(image) BETWEEN 1 AND 262144)
);

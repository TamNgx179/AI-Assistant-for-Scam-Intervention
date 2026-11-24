-- P6: FCM registration tokens, one row per app install. A token belongs to the account that
-- registered it last; the worker deletes tokens FCM reports as dead.
CREATE TABLE device_token (
    id           UUID          PRIMARY KEY,
    user_id      UUID          NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    token        VARCHAR(4096) NOT NULL,
    platform     VARCHAR(10)   NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL,
    last_seen_at TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_device_token_token UNIQUE (token),
    CONSTRAINT ck_device_token_platform CHECK (platform IN ('ANDROID', 'IOS'))
);

CREATE INDEX ix_device_token_user ON device_token (user_id, last_seen_at);

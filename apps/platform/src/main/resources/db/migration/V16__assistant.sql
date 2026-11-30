-- P19: the user's chat with the Secure Shark assistant. One row per question (USER) or answer
-- (ASSISTANT); an answer points at its question. Deleted with the account, or by the user at once.
CREATE TABLE assistant_message (
    seq                BIGINT        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id                 UUID          NOT NULL UNIQUE,
    user_id            UUID          NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    role               VARCHAR(9)    NOT NULL,
    body               VARCHAR(2000) NOT NULL,
    -- Answers only: written by the platform because the AI gave no usable answer.
    fallback           BOOLEAN       NOT NULL DEFAULT FALSE,
    -- Answers only: up to 3 follow-up questions, one per line.
    suggestions        VARCHAR(300),
    -- Questions only: the app's id, so a retry returns the stored answer.
    client_message_id  UUID,
    reply_to           UUID          REFERENCES assistant_message (id) ON DELETE CASCADE,
    created_at         TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_assistant_role CHECK (role IN ('USER', 'ASSISTANT')),
    CONSTRAINT ck_assistant_shape CHECK (
        (role = 'USER' AND client_message_id IS NOT NULL AND reply_to IS NULL)
        OR (role = 'ASSISTANT' AND client_message_id IS NULL AND reply_to IS NOT NULL))
);

CREATE UNIQUE INDEX uq_assistant_client ON assistant_message (user_id, client_message_id) WHERE client_message_id IS NOT NULL;
CREATE UNIQUE INDEX uq_assistant_reply ON assistant_message (reply_to) WHERE reply_to IS NOT NULL;
CREATE INDEX ix_assistant_user ON assistant_message (user_id, seq DESC);

INSERT INTO feature_flag (flag_key, enabled, updated_at) VALUES ('ASSISTANT', TRUE, now())
ON CONFLICT (flag_key) DO NOTHING;

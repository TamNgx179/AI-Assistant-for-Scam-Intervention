-- P11: transactional outbox. A row is written in the same transaction as the change it announces;
-- the api's OutboxPublisher sends it to RabbitMQ and marks it SENT only after the broker's ack.
-- Unsent rows are never deleted (SENT rows older than 7 days are cleaned up by the worker, P15).
CREATE TABLE outbox_event (
    id              BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id        UUID         NOT NULL,
    type            VARCHAR(64)  NOT NULL,
    routing_key     VARCHAR(128) NOT NULL,
    payload         JSONB        NOT NULL,
    schema_version  INTEGER      NOT NULL,
    correlation_id  VARCHAR(64),
    status          VARCHAR(16)  NOT NULL,
    attempts        INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ  NOT NULL,
    last_error      VARCHAR(200),
    created_at      TIMESTAMPTZ  NOT NULL,
    sent_at         TIMESTAMPTZ,
    CONSTRAINT uq_outbox_event_event_id UNIQUE (event_id),
    CONSTRAINT ck_outbox_event_status CHECK (status IN ('PENDING', 'SENT')),
    CONSTRAINT ck_outbox_event_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_outbox_event_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL)),
    CONSTRAINT ck_outbox_event_schema CHECK (schema_version >= 1)
);

-- The publisher's poll: due PENDING rows in id order. Small, because SENT rows are excluded.
CREATE INDEX ix_outbox_event_due ON outbox_event (next_attempt_at, id) WHERE status = 'PENDING';

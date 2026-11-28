CREATE TABLE review_transfer_view (
    transfer_id UUID PRIMARY KEY REFERENCES transfer(id),
    transfer_version BIGINT NOT NULL CHECK (transfer_version >= 0),
    sender_id UUID REFERENCES app_user(id) ON DELETE SET NULL,
    recipient_id UUID REFERENCES app_user(id) ON DELETE SET NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    status VARCHAR(16) NOT NULL,
    lane VARCHAR(8) NOT NULL,
    risk_level VARCHAR(8),
    hold_reason VARCHAR(24),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    released_at TIMESTAMPTZ,
    intervention_status VARCHAR(8),
    intervention_mode VARCHAR(8),
    recommendation VARCHAR(24),
    close_reason VARCHAR(24),
    closed_at TIMESTAMPTZ,
    last_event_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_review_transfer_time ON review_transfer_view(created_at DESC, transfer_id);
CREATE INDEX ix_review_transfer_status ON review_transfer_view(status, created_at DESC);
CREATE INDEX ix_review_transfer_risk ON review_transfer_view(risk_level, created_at DESC);

CREATE TABLE processed_event (
    event_id UUID NOT NULL,
    consumer VARCHAR(64) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(event_id, consumer)
);
CREATE INDEX ix_processed_event_retention ON processed_event(processed_at);
CREATE INDEX ix_outbox_sent_retention ON outbox_event(sent_at, id) WHERE status = 'SENT';
CREATE INDEX ix_transfer_stale ON transfer(created_at, id) WHERE status = 'ASSESSING';

CREATE TABLE shedlock (
    name VARCHAR(64) PRIMARY KEY,
    lock_until TIMESTAMP NOT NULL,
    locked_at TIMESTAMP NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);
ALTER TABLE intervention ADD COLUMN expiry_warning_queued_at TIMESTAMPTZ;

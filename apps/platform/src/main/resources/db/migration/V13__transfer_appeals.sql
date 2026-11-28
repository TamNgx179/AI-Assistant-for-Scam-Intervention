-- One sender complaint and one immutable decision per transfer. Original AI outputs are untouched.
CREATE TABLE transfer_appeal (
    id UUID NOT NULL UNIQUE,
    transfer_id UUID PRIMARY KEY REFERENCES transfer(id),
    requester_id UUID REFERENCES app_user(id) ON DELETE SET NULL,
    reason VARCHAR(500) NOT NULL CHECK (char_length(reason) BETWEEN 10 AND 500),
    requested_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE transfer_appeal_decision (
    transfer_id UUID PRIMARY KEY REFERENCES transfer_appeal(transfer_id),
    actor_id UUID REFERENCES app_user(id) ON DELETE SET NULL,
    action VARCHAR(16) NOT NULL CHECK (action IN ('APPROVE', 'CANCEL', 'REJECT')),
    reason VARCHAR(500) NOT NULL CHECK (char_length(reason) BETWEEN 10 AND 500),
    decided_at TIMESTAMPTZ NOT NULL,
    transfer_version BIGINT NOT NULL,
    before_status VARCHAR(16) NOT NULL,
    after_status VARCHAR(16) NOT NULL,
    approval_expires_at TIMESTAMPTZ,
    CHECK ((action='APPROVE') = (approval_expires_at IS NOT NULL))
);
CREATE INDEX ix_appeal_requested ON transfer_appeal(requested_at,id);

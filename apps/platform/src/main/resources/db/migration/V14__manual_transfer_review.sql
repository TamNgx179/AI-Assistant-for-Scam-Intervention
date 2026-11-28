-- Legacy request records remain for audit. New commands no longer require a request.
CREATE TABLE transfer_review_decision (
    sequence BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
    id UUID PRIMARY KEY,
    transfer_id UUID NOT NULL REFERENCES transfer(id),
    actor_id UUID REFERENCES app_user(id) ON DELETE SET NULL,
    action VARCHAR(16) NOT NULL CHECK (action IN ('APPROVE','CANCEL','REJECT')),
    reason VARCHAR(500) NOT NULL CHECK (char_length(reason) BETWEEN 10 AND 500),
    decided_at TIMESTAMPTZ NOT NULL,
    transfer_version BIGINT NOT NULL,
    before_status VARCHAR(16) NOT NULL,
    after_status VARCHAR(16) NOT NULL,
    approval_expires_at TIMESTAMPTZ,
    previous_decision_id UUID REFERENCES transfer_review_decision(id),
    provenance VARCHAR(16) NOT NULL CHECK (provenance IN ('MANUAL','LEGACY')),
    CHECK ((action='APPROVE') = (approval_expires_at IS NOT NULL))
);
CREATE INDEX ix_review_decision_transfer ON transfer_review_decision(transfer_id,sequence DESC);
INSERT INTO transfer_review_decision
(id,transfer_id,actor_id,action,reason,decided_at,transfer_version,before_status,after_status,approval_expires_at,provenance)
SELECT a.id,d.transfer_id,d.actor_id,d.action,d.reason,d.decided_at,d.transfer_version,
d.before_status,d.after_status,d.approval_expires_at,'LEGACY'
FROM transfer_appeal_decision d JOIN transfer_appeal a ON a.transfer_id=d.transfer_id
ORDER BY d.decided_at,a.id;

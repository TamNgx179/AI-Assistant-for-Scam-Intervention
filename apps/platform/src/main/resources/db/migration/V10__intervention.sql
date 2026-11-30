CREATE TABLE intervention (
    transfer_id UUID PRIMARY KEY REFERENCES transfer(id),
    status VARCHAR(8) NOT NULL CHECK (status IN ('OPEN', 'CLOSED')),
    mode VARCHAR(8) NOT NULL CHECK (mode IN ('AI', 'SCRIPTED')),
    turn_seq INTEGER NOT NULL CHECK (turn_seq BETWEEN 1 AND 6),
    scripted_answered INTEGER NOT NULL DEFAULT 0 CHECK (scripted_answered BETWEEN 0 AND 2),
    recommendation VARCHAR(24) CHECK (recommendation IN ('RELEASE_OK', 'CANCEL_SUGGESTED', 'UNSURE')),
    close_reason VARCHAR(24),
    created_at TIMESTAMPTZ NOT NULL,
    closed_at TIMESTAMPTZ,
    CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL))
);

CREATE TABLE dialogue_turn (
    transfer_id UUID NOT NULL REFERENCES intervention(transfer_id),
    seq INTEGER NOT NULL CHECK (seq BETWEEN 1 AND 6),
    question VARCHAR(500) NOT NULL,
    source VARCHAR(8) NOT NULL CHECK (source IN ('AI', 'SCRIPTED')),
    answer VARCHAR(500),
    claim_id UUID,
    claimed_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    result JSONB,
    PRIMARY KEY (transfer_id, seq)
);

-- Existing held transfers enter the same dialogue as newly held transfers.
INSERT INTO intervention(transfer_id, status, mode, turn_seq, created_at)
SELECT id, 'OPEN', hold_mode, 1, decided_at FROM transfer WHERE status = 'HELD';
INSERT INTO dialogue_turn(transfer_id, seq, question, source)
SELECT id, 1, first_question, hold_mode FROM transfer WHERE status = 'HELD';

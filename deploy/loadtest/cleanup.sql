-- P22 load test: removes every load-test user (lt0001..lt1000 and lt-template, all @loadtest.invalid)
-- and every row that points at their transfers. Safe to run more than once.
BEGIN;

CREATE TEMP TABLE lt_users AS SELECT id FROM app_user WHERE email LIKE '%@loadtest.invalid';
CREATE TEMP TABLE lt_transfers AS
  SELECT id FROM transfer WHERE user_id IN (SELECT id FROM lt_users) OR recipient_id IN (SELECT id FROM lt_users);

DELETE FROM dialogue_turn            WHERE transfer_id IN (SELECT id FROM lt_transfers);
DELETE FROM intervention             WHERE transfer_id IN (SELECT id FROM lt_transfers);
DELETE FROM transfer_appeal_decision WHERE transfer_id IN (SELECT id FROM lt_transfers);
DELETE FROM transfer_appeal          WHERE transfer_id IN (SELECT id FROM lt_transfers);
DELETE FROM transfer_review_decision WHERE transfer_id IN (SELECT id FROM lt_transfers);
DELETE FROM review_transfer_view     WHERE transfer_id IN (SELECT id FROM lt_transfers);
DELETE FROM ledger_entry             WHERE transfer_id IN (SELECT id FROM lt_transfers);
DELETE FROM outbox_event             WHERE payload->>'transferId' IN (SELECT id::text FROM lt_transfers)
                                        OR payload->>'userId' IN (SELECT id::text FROM lt_users);
DELETE FROM transfer                 WHERE id IN (SELECT id FROM lt_transfers);
DELETE FROM app_user                 WHERE id IN (SELECT id FROM lt_users);

SELECT (SELECT count(*) FROM app_user WHERE email LIKE '%@loadtest.invalid') AS users_left,
       (SELECT count(*) FROM transfer WHERE request_hash = 'loadtest-seed' OR note = 'loadtest') AS transfers_left;
COMMIT;

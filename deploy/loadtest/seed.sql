-- P22 load test: clones the template user (registered through the API as
-- lt-template@loadtest.invalid, with a PIN) into 1,000 load-test users lt0001..lt1000, and gives the
-- "green" senders lt0201..lt0500 one released transfer to lt0501..lt0800 so that the next transfer to
-- the same person is familiar and within their baseline. Everything is removed by cleanup.sql.
-- Run on the server: docker compose ... exec -T postgres psql -U $POSTGRES_USER -d $POSTGRES_DB -v ON_ERROR_STOP=1 < seed.sql
BEGIN;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM app_user WHERE email = 'lt-template@loadtest.invalid' AND pin_hash IS NOT NULL) THEN
    RAISE EXCEPTION 'template user lt-template@loadtest.invalid with a PIN is missing';
  END IF;
  IF EXISTS (SELECT 1 FROM app_user WHERE email LIKE 'lt____@loadtest.invalid') THEN
    RAISE EXCEPTION 'load-test users already exist: run cleanup.sql first';
  END IF;
  IF EXISTS (SELECT 1 FROM app_user WHERE account_number BETWEEN '7000000001' AND '7000001000') THEN
    RAISE EXCEPTION 'account numbers 7000000001..7000001000 are taken';
  END IF;
END $$;

CREATE TEMP TABLE lt_template AS SELECT * FROM app_user WHERE email = 'lt-template@loadtest.invalid';

DO $$
DECLARE i INT;
BEGIN
  FOR i IN 1..1000 LOOP
    UPDATE lt_template SET
      id = gen_random_uuid(),
      email = format('lt%s@loadtest.invalid', lpad(i::text, 4, '0')),
      username = format('lt%s', lpad(i::text, 4, '0')),
      account_number = '7' || lpad(i::text, 9, '0'),
      email_verified_at = now(),
      created_at = now(), updated_at = now(), version = 0;
    INSERT INTO app_user SELECT * FROM lt_template;
  END LOOP;
END $$;

-- Familiar recipient + baseline for the green senders (history only: no ledger rows, balances unchanged).
INSERT INTO transfer (id, user_id, recipient_id, recipient_account_number, amount_minor, note, status, lane,
                      signals, idempotency_key, request_hash, version, created_at, decided_at, released_at)
SELECT gen_random_uuid(), s.id, r.id, r.account_number, 10000000, 'loadtest-seed', 'RELEASED', 'GREEN',
       '{}'::jsonb, gen_random_uuid(), 'loadtest-seed', 1,
       now() - interval '1 day', now() - interval '1 day', now() - interval '1 day'
FROM generate_series(201, 500) AS g(i)
JOIN app_user s ON s.username = format('lt%s', lpad(g.i::text, 4, '0'))
JOIN app_user r ON r.username = format('lt%s', lpad((g.i + 300)::text, 4, '0'));

SELECT count(*) AS load_test_users FROM app_user WHERE email LIKE 'lt____@loadtest.invalid';
SELECT count(*) AS seeded_history FROM transfer WHERE request_hash = 'loadtest-seed';
COMMIT;

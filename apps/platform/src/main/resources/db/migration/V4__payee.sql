-- P5: in-app wallet identity (username, account number) and the payee directory.

-- Username: chosen by the user, set once; null until a Google-created account picks one.
ALTER TABLE app_user ADD COLUMN username VARCHAR(30);
ALTER TABLE app_user ADD CONSTRAINT uq_app_user_username UNIQUE (username);
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_username CHECK (
    username IS NULL
    OR (username ~ '^[a-z][a-z0-9._]{2,29}$' AND username NOT LIKE '%..%' AND username NOT LIKE '%.'));

-- Account number: 10 random digits, first digit 1-9, assigned by the server and never changed.
ALTER TABLE app_user ADD COLUMN account_number VARCHAR(10);

-- Existing (development) rows get a unique random number.
DO $$
DECLARE
    account RECORD;
    candidate TEXT;
BEGIN
    FOR account IN SELECT id FROM app_user WHERE account_number IS NULL LOOP
        LOOP
            candidate := (1000000000 + floor(random() * 9000000000))::BIGINT::TEXT;
            EXIT WHEN NOT EXISTS (SELECT 1 FROM app_user WHERE account_number = candidate);
        END LOOP;
        UPDATE app_user SET account_number = candidate WHERE id = account.id;
    END LOOP;
END $$;

ALTER TABLE app_user ALTER COLUMN account_number SET NOT NULL;
ALTER TABLE app_user ADD CONSTRAINT uq_app_user_account_number UNIQUE (account_number);
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_account_number CHECK (account_number ~ '^[1-9][0-9]{9}$');

-- Saved recipients: always another user of the app. Being saved here does NOT make a recipient
-- "familiar"; that is derived from RELEASED transfers.
CREATE TABLE payee (
    id           UUID         PRIMARY KEY,
    owner_id     UUID         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    recipient_id UUID         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    nickname     VARCHAR(80),
    created_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_payee_owner_recipient UNIQUE (owner_id, recipient_id),
    CONSTRAINT ck_payee_not_self CHECK (owner_id <> recipient_id)
);

CREATE INDEX ix_payee_owner_created ON payee (owner_id, created_at DESC);

ALTER TABLE app_user ADD COLUMN pin_hash VARCHAR(100);
ALTER TABLE app_user ADD COLUMN pin_failures INTEGER NOT NULL DEFAULT 0 CHECK (pin_failures >= 0);
ALTER TABLE app_user ADD COLUMN pin_locked_until TIMESTAMPTZ;
ALTER TABLE app_user ADD COLUMN pin_set_at TIMESTAMPTZ;
ALTER TABLE email_otp DROP CONSTRAINT ck_email_otp_purpose;
ALTER TABLE email_otp ADD CONSTRAINT ck_email_otp_purpose CHECK (purpose IN ('RESET', 'PIN_RESET'));

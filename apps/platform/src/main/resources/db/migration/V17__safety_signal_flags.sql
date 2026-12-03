-- P28a: switches for the scam-signal layer (docs/spec.md rules 61-70). All start on.
INSERT INTO feature_flag (flag_key, enabled, updated_at) VALUES
    ('SIGNAL_CALL', TRUE, now()),
    ('SIGNAL_SCREEN_CAPTURE', TRUE, now()),
    ('PAUSE_CHECK', TRUE, now())
ON CONFLICT (flag_key) DO NOTHING;

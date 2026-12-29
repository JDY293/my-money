-- MY-MONEY V11: Email verification send logs & preserve existing users as verified (PostgreSQL)
-- Existing users are marked email_verified = TRUE so current accounts are not locked out.
-- New signups explicitly insert email_verified = FALSE.

UPDATE users
SET email_verified = TRUE,
    updated_at = CURRENT_TIMESTAMP
WHERE email_verified = FALSE;

CREATE TABLE email_verification_send_logs (
    id          UUID PRIMARY KEY,
    user_id     UUID REFERENCES users(id) ON DELETE CASCADE,
    email       VARCHAR(255) NOT NULL,
    client_ip   VARCHAR(64) NOT NULL,
    send_type   VARCHAR(32) NOT NULL DEFAULT 'EMAIL_VERIFY'
                CHECK (send_type IN ('EMAIL_VERIFY', 'PASSWORD_RESET')),
    status      VARCHAR(32) NOT NULL
                CHECK (status IN ('SENT', 'FAILED', 'NOT_CONFIGURED')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_email_send_logs_email_time ON email_verification_send_logs(email, send_type, created_at DESC);
CREATE INDEX idx_email_send_logs_ip_time ON email_verification_send_logs(client_ip, send_type, created_at DESC);

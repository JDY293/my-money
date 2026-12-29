-- MY-MONEY V11: Email verification send logs & preserve existing users as verified (Oracle)
-- Existing users are marked email_verified = 1 so current accounts are not locked out.
-- New signups explicitly insert email_verified = 0.
-- DO NOT run automatically on production Oracle without explicit user approval.

UPDATE users
SET email_verified = 1,
    updated_at = CURRENT_TIMESTAMP
WHERE email_verified = 0;

CREATE TABLE email_verification_send_logs (
    id          VARCHAR2(36) PRIMARY KEY,
    user_id     VARCHAR2(36) REFERENCES users(id) ON DELETE CASCADE,
    email       VARCHAR2(255 CHAR) NOT NULL,
    client_ip   VARCHAR2(64 CHAR) NOT NULL,
    send_type   VARCHAR2(32 CHAR) DEFAULT 'EMAIL_VERIFY' NOT NULL
                CHECK (send_type IN ('EMAIL_VERIFY', 'PASSWORD_RESET')),
    status      VARCHAR2(32 CHAR) NOT NULL
                CHECK (status IN ('SENT', 'FAILED', 'NOT_CONFIGURED')),
    created_at  TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

CREATE INDEX idx_email_send_logs_email_time ON email_verification_send_logs(email, send_type, created_at DESC);
CREATE INDEX idx_email_send_logs_ip_time ON email_verification_send_logs(client_ip, send_type, created_at DESC);

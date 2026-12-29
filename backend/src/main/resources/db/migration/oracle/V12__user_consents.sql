-- MY-MONEY V12: Append-only user consent event log (Oracle)
-- Does NOT backfill consent records for existing users.
-- Existing users will be prompted to re-consent on next use.
-- DO NOT run automatically on production Oracle without explicit user approval.

CREATE TABLE user_consents (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    consent_code    VARCHAR2(64 CHAR) NOT NULL
                    CHECK (consent_code IN ('TERMS_OF_SERVICE', 'PRIVACY_POLICY_ACKNOWLEDGEMENT')),
    policy_version  VARCHAR2(32 CHAR) NOT NULL,
    action          VARCHAR2(16 CHAR) NOT NULL
                    CHECK (action IN ('AGREED', 'WITHDRAWN')),
    source          VARCHAR2(16 CHAR) NOT NULL
                    CHECK (source IN ('SIGNUP', 'SETTINGS', 'RECONSENT')),
    occurred_at     TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

CREATE INDEX idx_user_consents_user_doc
    ON user_consents(user_id, consent_code, policy_version, occurred_at DESC);

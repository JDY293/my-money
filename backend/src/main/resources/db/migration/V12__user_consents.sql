-- MY-MONEY V12: Append-only user consent event log (PostgreSQL)
-- Does NOT backfill consent records for existing users.
-- Existing users will be prompted to re-consent on next use.

CREATE TABLE user_consents (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    consent_code    VARCHAR(64) NOT NULL
                    CHECK (consent_code IN ('TERMS_OF_SERVICE', 'PRIVACY_POLICY_ACKNOWLEDGEMENT')),
    policy_version  VARCHAR(32) NOT NULL,
    action          VARCHAR(16) NOT NULL
                    CHECK (action IN ('AGREED', 'WITHDRAWN')),
    source          VARCHAR(16) NOT NULL
                    CHECK (source IN ('SIGNUP', 'SETTINGS', 'RECONSENT')),
    occurred_at     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_user_consents_user_doc
    ON user_consents(user_id, consent_code, policy_version, occurred_at DESC);

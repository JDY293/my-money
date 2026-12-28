-- Phase 8-2: Open Banking OAuth 2.0 one-time state storage (Oracle 23ai/26ai)
-- Stores SHA-256 hash of 256-bit cryptographically random state (never raw state).

CREATE TABLE bank_oauth_states (
    id             VARCHAR2(36) PRIMARY KEY,
    user_id        VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_code      VARCHAR2(32 CHAR) NOT NULL,
    provider_code  VARCHAR2(64 CHAR) NOT NULL,
    state_hash     VARCHAR2(128 CHAR) NOT NULL UNIQUE,
    redirect_uri   VARCHAR2(500 CHAR) NOT NULL,
    status         VARCHAR2(16 CHAR) DEFAULT 'PENDING' NOT NULL
                   CHECK (status IN ('PENDING', 'CONSUMED', 'EXPIRED', 'FAILED')),
    expires_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at    TIMESTAMP WITH TIME ZONE,
    created_at     TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

CREATE INDEX idx_bank_oauth_states_user ON bank_oauth_states(user_id, created_at DESC);

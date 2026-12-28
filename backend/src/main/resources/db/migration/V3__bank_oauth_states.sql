-- Phase 8-2: Open Banking OAuth 2.0 one-time state storage (PostgreSQL)
-- Stores SHA-256 hash of 256-bit cryptographically random state (never raw state).

CREATE TABLE bank_oauth_states (
    id             UUID PRIMARY KEY,
    user_id        UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_code      VARCHAR(32) NOT NULL,
    provider_code  VARCHAR(64) NOT NULL,
    state_hash     VARCHAR(128) NOT NULL UNIQUE,
    redirect_uri   VARCHAR(500) NOT NULL,
    status         VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                   CHECK (status IN ('PENDING', 'CONSUMED', 'EXPIRED', 'FAILED')),
    expires_at     TIMESTAMPTZ NOT NULL,
    consumed_at    TIMESTAMPTZ,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_bank_oauth_states_user ON bank_oauth_states(user_id, created_at DESC);

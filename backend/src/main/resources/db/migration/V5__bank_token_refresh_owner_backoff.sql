-- Phase 8-3 Hardening: Lock owner token and transient failure backoff (PostgreSQL)
ALTER TABLE bank_connections
    ADD COLUMN token_refresh_lock_owner UUID,
    ADD COLUMN next_refresh_attempt_at  TIMESTAMPTZ;

-- Phase 8-3 Hardening: Lock owner token and transient failure backoff (Oracle 23ai/26ai)
ALTER TABLE bank_connections ADD (
    token_refresh_lock_owner VARCHAR2(36),
    next_refresh_attempt_at  TIMESTAMP WITH TIME ZONE
);

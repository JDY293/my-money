-- Phase 8-3: Multi-instance safe DB lock column for OAuth Access Token refresh (Oracle 23ai/26ai)
ALTER TABLE bank_connections ADD (
    token_refresh_lock_until TIMESTAMP WITH TIME ZONE
);

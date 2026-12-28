-- Phase 8-3: Multi-instance safe DB lock column for OAuth Access Token refresh (PostgreSQL)
ALTER TABLE bank_connections
    ADD COLUMN token_refresh_lock_until TIMESTAMPTZ;

-- Phase 22: Soft-delete trash for transactions (PostgreSQL)
-- Strictly additive migration. Existing V1~V9 and historical transactions preserved.

ALTER TABLE transactions
    ADD COLUMN deleted_at TIMESTAMPTZ;

CREATE INDEX idx_transactions_user_deleted_at ON transactions(user_id, deleted_at);

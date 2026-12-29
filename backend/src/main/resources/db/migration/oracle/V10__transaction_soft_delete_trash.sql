-- Phase 22: Soft-delete trash for transactions (Oracle 23ai/26ai)
-- Strictly additive migration. Existing V1~V9 and historical transactions preserved.

ALTER TABLE transactions
    ADD (deleted_at TIMESTAMP WITH TIME ZONE);

CREATE INDEX idx_transactions_user_deleted_at ON transactions(user_id, deleted_at);

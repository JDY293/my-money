-- MY-MONEY V14: Explicit bank transfer marker on transactions (PostgreSQL)
-- Strictly additive nullable column. Existing rows remain NULL (unknown/unconfirmed).

ALTER TABLE transactions
    ADD COLUMN transfer_detected BOOLEAN DEFAULT NULL;

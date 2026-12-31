-- MY-MONEY V14: Explicit bank transfer marker on transactions (Oracle)
-- Strictly additive nullable column. Existing rows remain NULL (unknown/unconfirmed).
-- DO NOT run automatically on production Oracle without explicit user approval.

ALTER TABLE transactions
    ADD transfer_detected NUMBER(1) DEFAULT NULL CHECK (transfer_detected IN (0, 1));

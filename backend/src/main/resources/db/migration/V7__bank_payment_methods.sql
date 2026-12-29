-- Phase 19: Bank default payment methods for Android auto-collected transactions (PostgreSQL)
-- Strictly additive migration. Existing V1~V6 migrations and historical transactions preserved.

ALTER TABLE transactions
    ADD COLUMN payment_method VARCHAR(24) NOT NULL DEFAULT 'CASH'
    CONSTRAINT chk_transactions_payment_method
    CHECK (payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER'));

CREATE TABLE bank_payment_methods (
    id             UUID PRIMARY KEY,
    user_id        UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_code      VARCHAR(32) NOT NULL
                   CHECK (bank_code IN ('KAKAOBANK', 'IBK', 'WOORI')),
    payment_method VARCHAR(24) NOT NULL DEFAULT 'CASH'
                   CHECK (payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER')),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_bank_payment_methods_user_bank UNIQUE (user_id, bank_code)
);

CREATE INDEX idx_bank_payment_methods_user ON bank_payment_methods(user_id);

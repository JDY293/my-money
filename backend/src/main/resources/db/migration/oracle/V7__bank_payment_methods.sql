-- Phase 19: Bank default payment methods for Android auto-collected transactions (Oracle 23ai/26ai)
-- Strictly additive migration. Existing V1~V6 migrations and historical transactions preserved.

ALTER TABLE transactions
    ADD (
        payment_method VARCHAR2(24 CHAR) DEFAULT 'CASH' NOT NULL
            CONSTRAINT chk_transactions_payment_method
            CHECK (payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER'))
    );

CREATE TABLE bank_payment_methods (
    id             VARCHAR2(36) PRIMARY KEY,
    user_id        VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_code      VARCHAR2(32 CHAR) NOT NULL
                   CHECK (bank_code IN ('KAKAOBANK', 'IBK', 'WOORI')),
    payment_method VARCHAR2(24 CHAR) DEFAULT 'CASH' NOT NULL
                   CHECK (payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER')),
    created_at     TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT uk_bank_payment_methods_user_bank UNIQUE (user_id, bank_code)
);

CREATE INDEX idx_bank_payment_methods_user ON bank_payment_methods(user_id);

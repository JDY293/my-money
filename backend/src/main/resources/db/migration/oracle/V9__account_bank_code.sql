-- Phase 21: Link accounts directly to supported auto-collect bank codes (Oracle 23ai/26ai)
-- Strictly additive migration. V1~V8 and existing transactions/custom_payment_methods preserved.

ALTER TABLE accounts
    ADD (
        bank_code VARCHAR2(32 CHAR)
            CONSTRAINT chk_accounts_bank_code
            CHECK (bank_code IS NULL OR bank_code IN ('KAKAOBANK', 'IBK', 'WOORI'))
    );

CREATE INDEX idx_accounts_user_bank_code ON accounts(user_id, bank_code);

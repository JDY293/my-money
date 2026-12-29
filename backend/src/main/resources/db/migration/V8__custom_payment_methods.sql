-- Phase 20: Custom payment methods and transaction snapshot name (PostgreSQL)
-- Strictly additive migration. Existing V1~V7 migrations and historical transactions preserved.

CREATE TABLE custom_payment_methods (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code            VARCHAR(64) NOT NULL,
    name            VARCHAR(40) NOT NULL,
    normalized_name VARCHAR(40) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_custom_pm_user_code UNIQUE (user_id, code),
    CONSTRAINT uk_custom_pm_user_name UNIQUE (user_id, normalized_name),
    CONSTRAINT chk_custom_pm_code_prefix CHECK (code LIKE 'CUSTOM:%')
);

CREATE INDEX idx_custom_pm_user ON custom_payment_methods(user_id);

-- Expand transactions.payment_method and add snapshot name column
ALTER TABLE transactions DROP CONSTRAINT IF EXISTS chk_transactions_payment_method;
ALTER TABLE transactions ALTER COLUMN payment_method TYPE VARCHAR(64);
ALTER TABLE transactions ADD CONSTRAINT chk_transactions_payment_method
    CHECK (
        payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER')
        OR payment_method LIKE 'CUSTOM:%'
    );

ALTER TABLE transactions ADD COLUMN payment_method_name VARCHAR(40);

-- Expand bank_payment_methods.payment_method to allow server-validated CUSTOM:% codes
ALTER TABLE bank_payment_methods DROP CONSTRAINT IF EXISTS bank_payment_methods_payment_method_check;
ALTER TABLE bank_payment_methods ALTER COLUMN payment_method TYPE VARCHAR(64);
ALTER TABLE bank_payment_methods ADD CONSTRAINT chk_bank_pm_payment_method
    CHECK (
        payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER')
        OR payment_method LIKE 'CUSTOM:%'
    );

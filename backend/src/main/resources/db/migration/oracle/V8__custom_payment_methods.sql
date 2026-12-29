-- Phase 20: Custom payment methods and transaction snapshot name (Oracle 23ai/26ai)
-- Strictly additive migration. Existing V1~V7 migrations and historical transactions preserved.

CREATE TABLE custom_payment_methods (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code            VARCHAR2(64 CHAR) NOT NULL,
    name            VARCHAR2(40 CHAR) NOT NULL,
    normalized_name VARCHAR2(40 CHAR) NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT uk_custom_pm_user_code UNIQUE (user_id, code),
    CONSTRAINT uk_custom_pm_user_name UNIQUE (user_id, normalized_name),
    CONSTRAINT chk_custom_pm_code_prefix CHECK (code LIKE 'CUSTOM:%')
);

CREATE INDEX idx_custom_pm_user ON custom_payment_methods(user_id);

-- Expand transactions.payment_method and add snapshot name column
ALTER TABLE transactions DROP CONSTRAINT chk_transactions_payment_method;
ALTER TABLE transactions MODIFY (payment_method VARCHAR2(64 CHAR));
ALTER TABLE transactions ADD CONSTRAINT chk_transactions_payment_method
    CHECK (
        payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER')
        OR payment_method LIKE 'CUSTOM:%'
    );

ALTER TABLE transactions ADD (payment_method_name VARCHAR2(40 CHAR));

-- Expand bank_payment_methods.payment_method to allow server-validated CUSTOM:% codes
DECLARE
    v_name VARCHAR2(128);
BEGIN
    FOR r IN (
        SELECT constraint_name
        FROM user_constraints
        WHERE table_name = 'BANK_PAYMENT_METHODS'
          AND constraint_type = 'C'
          AND search_condition_vc LIKE '%CREDIT_CARD%'
          AND search_condition_vc LIKE '%DEBIT_CARD%'
    ) LOOP
        v_name := r.constraint_name;
        EXECUTE IMMEDIATE 'ALTER TABLE bank_payment_methods DROP CONSTRAINT ' || v_name;
    END LOOP;
END;
/

ALTER TABLE bank_payment_methods MODIFY (payment_method VARCHAR2(64 CHAR));
ALTER TABLE bank_payment_methods ADD CONSTRAINT chk_bank_pm_payment_method
    CHECK (
        payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER')
        OR payment_method LIKE 'CUSTOM:%'
    );

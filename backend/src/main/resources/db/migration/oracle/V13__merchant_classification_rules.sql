-- MY-MONEY V13: Per-user merchant classification history (Oracle)
-- Strictly additive migration. Existing transactions/categories/accounts are preserved.
-- DO NOT run automatically on production Oracle without explicit user approval.

CREATE TABLE merchant_classification_rules (
    id                  VARCHAR2(36) PRIMARY KEY,
    user_id             VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tx_type             VARCHAR2(16 CHAR) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE')),
    normalized_merchant VARCHAR2(200 CHAR) NOT NULL,
    display_merchant    VARCHAR2(200 CHAR) NOT NULL,
    default_title       VARCHAR2(200 CHAR) NOT NULL,
    category_id         VARCHAR2(36) REFERENCES categories(id) ON DELETE SET NULL,
    source              VARCHAR2(24 CHAR) NOT NULL CHECK (source IN ('USER', 'AI', 'RULE')),
    confidence          NUMBER(3) DEFAULT 100 NOT NULL CHECK (confidence >= 0 AND confidence <= 100),
    created_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT uk_merchant_class_user_type_key UNIQUE (user_id, tx_type, normalized_merchant)
);
-- Note: uk_merchant_class_user_type_key automatically creates a unique index
-- on (user_id, tx_type, normalized_merchant) in Oracle; a duplicate CREATE INDEX raises ORA-01408.

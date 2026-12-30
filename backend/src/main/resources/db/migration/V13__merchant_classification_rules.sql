-- MY-MONEY V13: Per-user merchant classification history (PostgreSQL)
-- Strictly additive migration. Existing transactions/categories/accounts are preserved.

CREATE TABLE merchant_classification_rules (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tx_type             VARCHAR(16) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE')),
    normalized_merchant VARCHAR(200) NOT NULL,
    display_merchant    VARCHAR(200) NOT NULL,
    default_title       VARCHAR(200) NOT NULL,
    category_id         UUID REFERENCES categories(id) ON DELETE SET NULL,
    source              VARCHAR(24) NOT NULL CHECK (source IN ('USER', 'AI', 'RULE')),
    confidence          INTEGER NOT NULL DEFAULT 100 CHECK (confidence >= 0 AND confidence <= 100),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_merchant_class_user_type_key UNIQUE (user_id, tx_type, normalized_merchant)
);
-- Note: uk_merchant_class_user_type_key already creates a unique btree index
-- on (user_id, tx_type, normalized_merchant) in PostgreSQL.

-- Phase 7-6: Bank Integration & Auto-Bookkeeping Extension (Oracle 26ai)
-- Strictly additive migration. Never drops or truncates existing data.

ALTER TABLE bank_connections ADD (
    access_token_enc       VARCHAR2(2000 CHAR),
    refresh_token_enc      VARCHAR2(2000 CHAR),
    token_expires_at       TIMESTAMP WITH TIME ZONE,
    consent_scope          VARCHAR2(255 CHAR),
    consent_expires_at     TIMESTAMP WITH TIME ZONE,
    sync_cursor            VARCHAR2(255 CHAR),
    external_user_seq_no   VARCHAR2(128 CHAR)
);

ALTER TABLE accounts ADD (
    is_hidden        NUMBER(1) DEFAULT 0 NOT NULL CHECK (is_hidden IN (0, 1)),
    fintech_use_num  VARCHAR2(128 CHAR)
);

ALTER TABLE transactions ADD (
    tx_status            VARCHAR2(16 CHAR) DEFAULT 'NORMAL' NOT NULL
                         CHECK (tx_status IN ('NORMAL', 'CANCELED', 'CORRECTED')),
    original_tx_id       VARCHAR2(36) REFERENCES transactions(id) ON DELETE SET NULL,
    category_source      VARCHAR2(16 CHAR) DEFAULT 'USER' NOT NULL
                         CHECK (category_source IN ('AUTO', 'USER')),
    category_confidence  NUMBER(3) DEFAULT 100 NOT NULL
                         CHECK (category_confidence BETWEEN 0 AND 100),
    counterparty_name    VARCHAR2(200 CHAR),
    balance_after        NUMBER(19)
);

ALTER TABLE sync_logs ADD (
    retry_count NUMBER(5) DEFAULT 0 NOT NULL
);

CREATE INDEX idx_transactions_orig_tx ON transactions(original_tx_id);
CREATE INDEX idx_transactions_status ON transactions(user_id, tx_status);

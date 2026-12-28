-- Phase 7-6: Bank Integration & Auto-Bookkeeping Extension (PostgreSQL)
-- Strictly additive migration. Never drops or truncates existing data.

ALTER TABLE bank_connections
    ADD COLUMN access_token_enc      TEXT,
    ADD COLUMN refresh_token_enc     TEXT,
    ADD COLUMN token_expires_at      TIMESTAMPTZ,
    ADD COLUMN consent_scope         VARCHAR(255),
    ADD COLUMN consent_expires_at    TIMESTAMPTZ,
    ADD COLUMN sync_cursor           VARCHAR(255),
    ADD COLUMN external_user_seq_no  VARCHAR(128);

ALTER TABLE accounts
    ADD COLUMN is_hidden        BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN fintech_use_num  VARCHAR(128);

ALTER TABLE transactions
    ADD COLUMN tx_status            VARCHAR(16) NOT NULL DEFAULT 'NORMAL'
                                    CHECK (tx_status IN ('NORMAL', 'CANCELED', 'CORRECTED')),
    ADD COLUMN original_tx_id       UUID REFERENCES transactions(id) ON DELETE SET NULL,
    ADD COLUMN category_source      VARCHAR(16) NOT NULL DEFAULT 'USER'
                                    CHECK (category_source IN ('AUTO', 'USER')),
    ADD COLUMN category_confidence  INTEGER NOT NULL DEFAULT 100
                                    CHECK (category_confidence BETWEEN 0 AND 100),
    ADD COLUMN counterparty_name    VARCHAR(200),
    ADD COLUMN balance_after        BIGINT;

ALTER TABLE sync_logs
    ADD COLUMN retry_count INTEGER NOT NULL DEFAULT 0;

CREATE INDEX idx_transactions_orig_tx ON transactions(original_tx_id);
CREATE INDEX idx_transactions_status ON transactions(user_id, tx_status);

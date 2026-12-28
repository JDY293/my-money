-- MY-MONEY Local Service Schema (Oracle Database 26ai Free / FREEPDB1)
-- Preserves all 15 tables, constraints, cascades, and uniqueness semantics of PostgreSQL V1__init.sql.
-- Note: CHAR length semantics are used for VARCHAR2 columns to safely accommodate Korean UTF-8 strings.

CREATE TABLE users (
    id              VARCHAR2(36) PRIMARY KEY,
    email           VARCHAR2(255 CHAR) NOT NULL UNIQUE,
    password_hash   VARCHAR2(255 CHAR) NOT NULL,
    display_name    VARCHAR2(100 CHAR) NOT NULL,
    email_verified  NUMBER(1) DEFAULT 0 NOT NULL CHECK (email_verified IN (0, 1)),
    role            VARCHAR2(32 CHAR) DEFAULT 'USER' NOT NULL,
    status          VARCHAR2(32 CHAR) DEFAULT 'ACTIVE' NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

CREATE TABLE user_settings (
    user_id         VARCHAR2(36) PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    currency        VARCHAR2(8 CHAR) DEFAULT 'KRW' NOT NULL,
    theme           VARCHAR2(16 CHAR) DEFAULT 'light' NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

CREATE TABLE refresh_tokens (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash      VARCHAR2(128 CHAR) NOT NULL UNIQUE,
    family_id       VARCHAR2(36) NOT NULL,
    device_label    VARCHAR2(255 CHAR) DEFAULT 'Web Browser' NOT NULL,
    expires_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at      TIMESTAMP WITH TIME ZONE,
    replaced_by     VARCHAR2(36),
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens(user_id);
CREATE INDEX idx_refresh_tokens_family ON refresh_tokens(family_id);

CREATE TABLE verification_tokens (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_type      VARCHAR2(32 CHAR) NOT NULL CHECK (token_type IN ('EMAIL_VERIFY', 'PASSWORD_RESET')),
    token_hash      VARCHAR2(128 CHAR) NOT NULL UNIQUE,
    expires_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at         TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_verification_tokens_user ON verification_tokens(user_id, token_type);

CREATE TABLE bank_connections (
    id                        VARCHAR2(36) PRIMARY KEY,
    user_id                   VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider_code             VARCHAR2(64 CHAR) NOT NULL,
    bank_code                 VARCHAR2(32 CHAR) NOT NULL,
    bank_name                 VARCHAR2(64 CHAR) NOT NULL,
    status                    VARCHAR2(32 CHAR) NOT NULL
                              CHECK (status IN ('NOT_CONNECTED', 'CONNECTING', 'CONNECTED', 'SYNCING', 'EXPIRED', 'ERROR')),
    encrypted_credential_ref  VARCHAR2(2000 CHAR),
    auto_sync_enabled         NUMBER(1) DEFAULT 0 NOT NULL CHECK (auto_sync_enabled IN (0, 1)),
    last_synced_at            TIMESTAMP WITH TIME ZONE,
    last_sync_status          VARCHAR2(32 CHAR),
    last_inserted_count       NUMBER(10) DEFAULT 0 NOT NULL,
    last_skipped_dup_count    NUMBER(10) DEFAULT 0 NOT NULL,
    failure_reason            VARCHAR2(2000 CHAR),
    is_mock                   NUMBER(1) DEFAULT 0 NOT NULL CHECK (is_mock IN (0, 1)),
    created_at                TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at                TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_bank_connections_user ON bank_connections(user_id);

CREATE TABLE accounts (
    id                    VARCHAR2(36) PRIMARY KEY,
    user_id               VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id    VARCHAR2(36) REFERENCES bank_connections(id) ON DELETE SET NULL,
    external_account_id   VARCHAR2(128 CHAR),
    name                  VARCHAR2(100 CHAR) NOT NULL,
    account_type          VARCHAR2(50 CHAR) NOT NULL,
    initial_balance       NUMBER(19) DEFAULT 0 NOT NULL,
    masked_account_number VARCHAR2(64 CHAR),
    is_active             NUMBER(1) DEFAULT 1 NOT NULL CHECK (is_active IN (0, 1)),
    last_synced_at        TIMESTAMP WITH TIME ZONE,
    created_at            TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at            TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_accounts_user ON accounts(user_id);
-- Partial unique index equivalent: WHERE external_account_id IS NOT NULL
CREATE UNIQUE INDEX uk_accounts_ext ON accounts (
    CASE WHEN external_account_id IS NOT NULL THEN user_id END,
    CASE WHEN external_account_id IS NOT NULL THEN bank_connection_id END,
    CASE WHEN external_account_id IS NOT NULL THEN external_account_id END
);

CREATE TABLE categories (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name            VARCHAR2(64 CHAR) NOT NULL,
    tx_type         VARCHAR2(16 CHAR) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE')),
    color           VARCHAR2(16 CHAR) NOT NULL,
    is_default      NUMBER(1) DEFAULT 0 NOT NULL CHECK (is_default IN (0, 1)),
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_categories_user ON categories(user_id, tx_type);

CREATE TABLE recurring_rules (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tx_type         VARCHAR2(16 CHAR) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE')),
    title           VARCHAR2(150 CHAR) NOT NULL,
    amount          NUMBER(19) NOT NULL CHECK (amount > 0),
    category_id     VARCHAR2(36) REFERENCES categories(id) ON DELETE SET NULL,
    account_id      VARCHAR2(36) REFERENCES accounts(id) ON DELETE SET NULL,
    frequency       VARCHAR2(16 CHAR) NOT NULL CHECK (frequency IN ('DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')),
    start_date      DATE NOT NULL,
    end_date        DATE,
    next_date       DATE NOT NULL,
    is_active       NUMBER(1) DEFAULT 1 NOT NULL CHECK (is_active IN (0, 1)),
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_recurring_rules_user ON recurring_rules(user_id);

CREATE TABLE transactions (
    id                 VARCHAR2(36) PRIMARY KEY,
    user_id            VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tx_type            VARCHAR2(16 CHAR) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE', 'TRANSFER')),
    amount             NUMBER(19) NOT NULL CHECK (amount > 0),
    tx_date            DATE NOT NULL,
    category_id        VARCHAR2(36) REFERENCES categories(id) ON DELETE SET NULL,
    account_id         VARCHAR2(36) REFERENCES accounts(id) ON DELETE SET NULL,
    from_account_id    VARCHAR2(36) REFERENCES accounts(id) ON DELETE SET NULL,
    to_account_id      VARCHAR2(36) REFERENCES accounts(id) ON DELETE SET NULL,
    recurring_rule_id  VARCHAR2(36) REFERENCES recurring_rules(id) ON DELETE SET NULL,
    -- Oracle treats empty string ('') as NULL; keep nullable here and normalize to "" in Java DTO layer (Phase 7-5).
    title              VARCHAR2(200 CHAR),
    memo               VARCHAR2(4000 CHAR),
    source_type        VARCHAR2(24 CHAR) DEFAULT 'MANUAL' NOT NULL
                       CHECK (source_type IN ('MANUAL', 'EXCEL_IMPORT', 'BANK_API', 'RECURRING')),
    external_tx_id     VARCHAR2(160 CHAR),
    import_hash        VARCHAR2(128 CHAR),
    created_at         TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at         TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT chk_transfer_accounts CHECK (
        (tx_type = 'TRANSFER' AND from_account_id IS NOT NULL AND to_account_id IS NOT NULL AND from_account_id <> to_account_id)
        OR (tx_type IN ('INCOME', 'EXPENSE'))
    )
);
CREATE INDEX idx_transactions_user_date ON transactions(user_id, tx_date DESC, created_at DESC);
CREATE INDEX idx_transactions_user_account ON transactions(user_id, account_id, tx_date DESC);
-- Partial unique index equivalent: WHERE import_hash IS NOT NULL
CREATE UNIQUE INDEX uk_transactions_import_hash ON transactions (
    CASE WHEN import_hash IS NOT NULL THEN user_id END,
    CASE WHEN import_hash IS NOT NULL THEN source_type END,
    CASE WHEN import_hash IS NOT NULL THEN import_hash END
);
-- Partial unique index equivalent: WHERE external_tx_id IS NOT NULL
CREATE UNIQUE INDEX uk_transactions_external_id ON transactions (
    CASE WHEN external_tx_id IS NOT NULL THEN user_id END,
    CASE WHEN external_tx_id IS NOT NULL THEN source_type END,
    CASE WHEN external_tx_id IS NOT NULL THEN external_tx_id END
);

CREATE TABLE recurring_occurrences (
    id                  VARCHAR2(36) PRIMARY KEY,
    user_id             VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    recurring_rule_id   VARCHAR2(36) NOT NULL REFERENCES recurring_rules(id) ON DELETE CASCADE,
    scheduled_date      DATE NOT NULL,
    transaction_id      VARCHAR2(36) REFERENCES transactions(id) ON DELETE SET NULL,
    status              VARCHAR2(16 CHAR) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'SKIPPED')),
    CONSTRAINT uk_recurring_occ_rule_date UNIQUE (recurring_rule_id, scheduled_date)
);
CREATE INDEX idx_recurring_occ_user ON recurring_occurrences(user_id, status);

CREATE TABLE budgets (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    year_month      CHAR(7 CHAR) NOT NULL,
    category_id     VARCHAR2(36) REFERENCES categories(id) ON DELETE CASCADE,
    amount          NUMBER(19) NOT NULL CHECK (amount >= 0),
    updated_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE UNIQUE INDEX uk_budgets_user_ym_cat ON budgets (
    user_id,
    year_month,
    NVL(category_id, '00000000-0000-0000-0000-000000000000')
);

CREATE TABLE savings_goals (
    id              VARCHAR2(36) PRIMARY KEY,
    user_id         VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name            VARCHAR2(150 CHAR) NOT NULL,
    target_amount   NUMBER(19) NOT NULL CHECK (target_amount > 0),
    current_amount  NUMBER(19) DEFAULT 0 NOT NULL CHECK (current_amount >= 0),
    target_date     DATE,
    is_completed    NUMBER(1) DEFAULT 0 NOT NULL CHECK (is_completed IN (0, 1)),
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_savings_goals_user ON savings_goals(user_id);

CREATE TABLE sync_jobs (
    id                  VARCHAR2(36) PRIMARY KEY,
    user_id             VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id  VARCHAR2(36) NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
    trigger_type        VARCHAR2(16 CHAR) NOT NULL CHECK (trigger_type IN ('AUTO', 'MANUAL')),
    status              VARCHAR2(24 CHAR) NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    requested_at        TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    started_at          TIMESTAMP WITH TIME ZONE,
    finished_at         TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_sync_jobs_user ON sync_jobs(user_id, requested_at DESC);

CREATE TABLE sync_logs (
    id                      VARCHAR2(36) PRIMARY KEY,
    user_id                 VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id      VARCHAR2(36) NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
    sync_job_id             VARCHAR2(36) REFERENCES sync_jobs(id) ON DELETE SET NULL,
    trigger_type            VARCHAR2(16 CHAR) NOT NULL CHECK (trigger_type IN ('AUTO', 'MANUAL')),
    status                  VARCHAR2(16 CHAR) NOT NULL CHECK (status IN ('SUCCESS', 'PARTIAL', 'FAILED')),
    fetched_count           NUMBER(10) DEFAULT 0 NOT NULL,
    inserted_count          NUMBER(10) DEFAULT 0 NOT NULL,
    skipped_duplicate_count NUMBER(10) DEFAULT 0 NOT NULL,
    error_message           VARCHAR2(4000 CHAR),
    is_mock                 NUMBER(1) DEFAULT 0 NOT NULL CHECK (is_mock IN (0, 1)),
    started_at              TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    finished_at             TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_sync_logs_user ON sync_logs(user_id, started_at DESC);

CREATE TABLE external_transaction_map (
    id                  VARCHAR2(36) PRIMARY KEY,
    user_id             VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id  VARCHAR2(36) NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
    external_tx_id      VARCHAR2(160 CHAR) NOT NULL,
    transaction_id      VARCHAR2(36) NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    raw_payload_hash    VARCHAR2(128 CHAR),
    created_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT uk_ext_tx_map UNIQUE (user_id, bank_connection_id, external_tx_id)
);

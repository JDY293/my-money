-- MY-MONEY Public Service Schema (PostgreSQL)
-- Amounts: BIGINT (KRW integer), Keys: UUID, Timestamps: TIMESTAMPTZ
-- Every user-owned table enforces user_id FK.

CREATE TABLE users (
    id              UUID PRIMARY KEY,
    email           VARCHAR(255) NOT NULL UNIQUE,
    password_hash   VARCHAR(255) NOT NULL,
    display_name    VARCHAR(100) NOT NULL,
    email_verified  BOOLEAN NOT NULL DEFAULT FALSE,
    role            VARCHAR(32) NOT NULL DEFAULT 'USER',
    status          VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE user_settings (
    user_id         UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    currency        VARCHAR(8) NOT NULL DEFAULT 'KRW',
    theme           VARCHAR(16) NOT NULL DEFAULT 'light',
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE refresh_tokens (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash      VARCHAR(128) NOT NULL UNIQUE,
    family_id       UUID NOT NULL,
    device_label    VARCHAR(255) NOT NULL DEFAULT 'Web Browser',
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ,
    replaced_by     UUID,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens(user_id);
CREATE INDEX idx_refresh_tokens_family ON refresh_tokens(family_id);

CREATE TABLE verification_tokens (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_type      VARCHAR(32) NOT NULL CHECK (token_type IN ('EMAIL_VERIFY', 'PASSWORD_RESET')),
    token_hash      VARCHAR(128) NOT NULL UNIQUE,
    expires_at      TIMESTAMPTZ NOT NULL,
    used_at         TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_verification_tokens_user ON verification_tokens(user_id, token_type);

CREATE TABLE bank_connections (
    id                        UUID PRIMARY KEY,
    user_id                   UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider_code             VARCHAR(64) NOT NULL,
    bank_code                 VARCHAR(32) NOT NULL,
    bank_name                 VARCHAR(64) NOT NULL,
    status                    VARCHAR(32) NOT NULL CHECK (status IN ('NOT_CONNECTED', 'CONNECTING', 'CONNECTED', 'SYNCING', 'EXPIRED', 'ERROR')),
    encrypted_credential_ref  TEXT,
    auto_sync_enabled         BOOLEAN NOT NULL DEFAULT FALSE,
    last_synced_at            TIMESTAMPTZ,
    last_sync_status          VARCHAR(32),
    last_inserted_count       INTEGER NOT NULL DEFAULT 0,
    last_skipped_dup_count    INTEGER NOT NULL DEFAULT 0,
    failure_reason            TEXT,
    is_mock                   BOOLEAN NOT NULL DEFAULT FALSE,
    created_at                TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_bank_connections_user ON bank_connections(user_id);

CREATE TABLE accounts (
    id                    UUID PRIMARY KEY,
    user_id               UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id    UUID REFERENCES bank_connections(id) ON DELETE SET NULL,
    external_account_id   VARCHAR(128),
    name                  VARCHAR(100) NOT NULL,
    account_type          VARCHAR(50) NOT NULL,
    initial_balance       BIGINT NOT NULL DEFAULT 0,
    masked_account_number VARCHAR(64),
    is_active             BOOLEAN NOT NULL DEFAULT TRUE,
    last_synced_at        TIMESTAMPTZ,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_accounts_user ON accounts(user_id);
CREATE UNIQUE INDEX uk_accounts_ext ON accounts(user_id, bank_connection_id, external_account_id)
    WHERE external_account_id IS NOT NULL;

CREATE TABLE categories (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name            VARCHAR(64) NOT NULL,
    tx_type         VARCHAR(16) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE')),
    color           VARCHAR(16) NOT NULL,
    is_default      BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_categories_user ON categories(user_id, tx_type);

CREATE TABLE recurring_rules (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tx_type         VARCHAR(16) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE')),
    title           VARCHAR(150) NOT NULL,
    amount          BIGINT NOT NULL CHECK (amount > 0),
    category_id     UUID REFERENCES categories(id) ON DELETE SET NULL,
    account_id      UUID REFERENCES accounts(id) ON DELETE SET NULL,
    frequency       VARCHAR(16) NOT NULL CHECK (frequency IN ('DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')),
    start_date      DATE NOT NULL,
    end_date        DATE,
    next_date       DATE NOT NULL,
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_recurring_rules_user ON recurring_rules(user_id);

CREATE TABLE transactions (
    id                 UUID PRIMARY KEY,
    user_id            UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tx_type            VARCHAR(16) NOT NULL CHECK (tx_type IN ('INCOME', 'EXPENSE', 'TRANSFER')),
    amount             BIGINT NOT NULL CHECK (amount > 0),
    tx_date            DATE NOT NULL,
    category_id        UUID REFERENCES categories(id) ON DELETE SET NULL,
    account_id         UUID REFERENCES accounts(id) ON DELETE SET NULL,
    from_account_id    UUID REFERENCES accounts(id) ON DELETE SET NULL,
    to_account_id      UUID REFERENCES accounts(id) ON DELETE SET NULL,
    recurring_rule_id  UUID REFERENCES recurring_rules(id) ON DELETE SET NULL,
    title              VARCHAR(200) NOT NULL DEFAULT '',
    memo               TEXT NOT NULL DEFAULT '',
    source_type        VARCHAR(24) NOT NULL DEFAULT 'MANUAL'
                       CHECK (source_type IN ('MANUAL', 'EXCEL_IMPORT', 'BANK_API', 'RECURRING')),
    external_tx_id     VARCHAR(160),
    import_hash        VARCHAR(128),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_transfer_accounts CHECK (
        (tx_type = 'TRANSFER' AND from_account_id IS NOT NULL AND to_account_id IS NOT NULL AND from_account_id <> to_account_id)
        OR (tx_type IN ('INCOME', 'EXPENSE'))
    )
);
CREATE INDEX idx_transactions_user_date ON transactions(user_id, tx_date DESC, created_at DESC);
CREATE INDEX idx_transactions_user_account ON transactions(user_id, account_id, tx_date DESC);
CREATE UNIQUE INDEX uk_transactions_import_hash ON transactions(user_id, source_type, import_hash)
    WHERE import_hash IS NOT NULL;
CREATE UNIQUE INDEX uk_transactions_external_id ON transactions(user_id, source_type, external_tx_id)
    WHERE external_tx_id IS NOT NULL;

CREATE TABLE recurring_occurrences (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    recurring_rule_id   UUID NOT NULL REFERENCES recurring_rules(id) ON DELETE CASCADE,
    scheduled_date      DATE NOT NULL,
    transaction_id      UUID REFERENCES transactions(id) ON DELETE SET NULL,
    status              VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'SKIPPED')),
    UNIQUE (recurring_rule_id, scheduled_date)
);
CREATE INDEX idx_recurring_occ_user ON recurring_occurrences(user_id, status);

CREATE TABLE budgets (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    year_month      CHAR(7) NOT NULL,
    category_id     UUID REFERENCES categories(id) ON DELETE CASCADE,
    amount          BIGINT NOT NULL CHECK (amount >= 0),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX uk_budgets_user_ym_cat ON budgets(
    user_id,
    year_month,
    COALESCE(category_id, '00000000-0000-0000-0000-000000000000'::uuid)
);

CREATE TABLE savings_goals (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name            VARCHAR(150) NOT NULL,
    target_amount   BIGINT NOT NULL CHECK (target_amount > 0),
    current_amount  BIGINT NOT NULL DEFAULT 0 CHECK (current_amount >= 0),
    target_date     DATE,
    is_completed    BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_savings_goals_user ON savings_goals(user_id);

CREATE TABLE sync_jobs (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id  UUID NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
    trigger_type        VARCHAR(16) NOT NULL CHECK (trigger_type IN ('AUTO', 'MANUAL')),
    status              VARCHAR(24) NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    requested_at        TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at          TIMESTAMPTZ,
    finished_at         TIMESTAMPTZ
);
CREATE INDEX idx_sync_jobs_user ON sync_jobs(user_id, requested_at DESC);

CREATE TABLE sync_logs (
    id                      UUID PRIMARY KEY,
    user_id                 UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id      UUID NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
    sync_job_id             UUID REFERENCES sync_jobs(id) ON DELETE SET NULL,
    trigger_type            VARCHAR(16) NOT NULL CHECK (trigger_type IN ('AUTO', 'MANUAL')),
    status                  VARCHAR(16) NOT NULL CHECK (status IN ('SUCCESS', 'PARTIAL', 'FAILED')),
    fetched_count           INTEGER NOT NULL DEFAULT 0,
    inserted_count          INTEGER NOT NULL DEFAULT 0,
    skipped_duplicate_count INTEGER NOT NULL DEFAULT 0,
    error_message           TEXT,
    is_mock                 BOOLEAN NOT NULL DEFAULT FALSE,
    started_at              TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at             TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_sync_logs_user ON sync_logs(user_id, started_at DESC);

CREATE TABLE external_transaction_map (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    bank_connection_id  UUID NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
    external_tx_id      VARCHAR(160) NOT NULL,
    transaction_id      UUID NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    raw_payload_hash    VARCHAR(128),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, bank_connection_id, external_tx_id)
);

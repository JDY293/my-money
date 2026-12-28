-- Phase 8-4: Android notification ingest tables & source_type expansion (PostgreSQL)
-- Strictly additive migration. Existing V1~V5 data preserved.

ALTER TABLE transactions DROP CONSTRAINT IF EXISTS transactions_source_type_check;
ALTER TABLE transactions ADD CONSTRAINT chk_transactions_source_type
    CHECK (source_type IN ('MANUAL', 'EXCEL_IMPORT', 'BANK_API', 'RECURRING', 'ANDROID_NOTIFICATION'));

CREATE TABLE notification_pairing_codes (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash   VARCHAR(128) NOT NULL UNIQUE,
    status      VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                CHECK (status IN ('PENDING', 'CONSUMED', 'EXPIRED')),
    expires_at  TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_notif_pair_user ON notification_pairing_codes(user_id, created_at DESC);

CREATE TABLE notification_devices (
    id            UUID PRIMARY KEY,
    user_id       UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_name   VARCHAR(120) NOT NULL,
    platform      VARCHAR(32) NOT NULL DEFAULT 'ANDROID',
    token_hash    VARCHAR(128) NOT NULL UNIQUE,
    status        VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
                  CHECK (status IN ('ACTIVE', 'REVOKED')),
    last_seen_at  TIMESTAMPTZ,
    revoked_at    TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_notif_dev_user ON notification_devices(user_id, created_at DESC);

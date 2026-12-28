-- Phase 8-4: Android notification ingest tables & source_type expansion (Oracle 23ai/26ai)
-- Strictly additive migration. Existing V1~V5 data preserved.

DECLARE
    v_name VARCHAR2(128);
BEGIN
    FOR r IN (
        SELECT constraint_name
        FROM user_constraints
        WHERE table_name = 'TRANSACTIONS'
          AND constraint_type = 'C'
          AND search_condition_vc LIKE '%EXCEL_IMPORT%'
          AND search_condition_vc LIKE '%BANK_API%'
    ) LOOP
        v_name := r.constraint_name;
        EXECUTE IMMEDIATE 'ALTER TABLE transactions DROP CONSTRAINT ' || v_name;
    END LOOP;
END;
/

ALTER TABLE transactions ADD CONSTRAINT chk_transactions_source_type
    CHECK (source_type IN ('MANUAL', 'EXCEL_IMPORT', 'BANK_API', 'RECURRING', 'ANDROID_NOTIFICATION'));

CREATE TABLE notification_pairing_codes (
    id          VARCHAR2(36) PRIMARY KEY,
    user_id     VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash   VARCHAR2(128 CHAR) NOT NULL UNIQUE,
    status      VARCHAR2(16 CHAR) DEFAULT 'PENDING' NOT NULL
                CHECK (status IN ('PENDING', 'CONSUMED', 'EXPIRED')),
    expires_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE,
    created_at  TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_notif_pair_user ON notification_pairing_codes(user_id, created_at DESC);

CREATE TABLE notification_devices (
    id            VARCHAR2(36) PRIMARY KEY,
    user_id       VARCHAR2(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_name   VARCHAR2(120 CHAR) NOT NULL,
    platform      VARCHAR2(32 CHAR) DEFAULT 'ANDROID' NOT NULL,
    token_hash    VARCHAR2(128 CHAR) NOT NULL UNIQUE,
    status        VARCHAR2(16 CHAR) DEFAULT 'ACTIVE' NOT NULL
                  CHECK (status IN ('ACTIVE', 'REVOKED')),
    last_seen_at  TIMESTAMP WITH TIME ZONE,
    revoked_at    TIMESTAMP WITH TIME ZONE,
    created_at    TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX idx_notif_dev_user ON notification_devices(user_id, created_at DESC);

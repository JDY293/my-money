package com.mymoney.notification;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.common.ApiException;
import com.mymoney.notification.NotificationIngestDtos.DevicePairRequest;
import com.mymoney.notification.NotificationIngestDtos.IngestTransactionRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:mymoney_notif;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "app.bank.mock-enabled=true",
    "app.email.provider-configured=false"
})
class NotificationIngestTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService authService;
    @Autowired NotificationIngestService service;
    @Autowired com.mymoney.ledger.LedgerService ledgerService;

    @BeforeEach
    void initSchema() {
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("""
            CREATE TABLE users (
                id UUID PRIMARY KEY, email VARCHAR(255) NOT NULL UNIQUE, password_hash VARCHAR(255) NOT NULL,
                display_name VARCHAR(100) NOT NULL, email_verified BOOLEAN NOT NULL DEFAULT FALSE,
                role VARCHAR(32) NOT NULL DEFAULT 'USER', status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE user_settings (
                user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
                currency VARCHAR(8) NOT NULL DEFAULT 'KRW', theme VARCHAR(16) NOT NULL DEFAULT 'light',
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE verification_tokens (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                token_type VARCHAR(32) NOT NULL, token_hash VARCHAR(128) NOT NULL UNIQUE,
                expires_at TIMESTAMP WITH TIME ZONE NOT NULL, used_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE email_verification_send_logs (
                id UUID PRIMARY KEY, user_id UUID REFERENCES users(id) ON DELETE CASCADE,
                email VARCHAR(255) NOT NULL, client_ip VARCHAR(64) NOT NULL,
                send_type VARCHAR(32) NOT NULL DEFAULT 'EMAIL_VERIFY',
                status VARCHAR(32) NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE user_consents (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                consent_code VARCHAR(64) NOT NULL, policy_version VARCHAR(32) NOT NULL,
                action VARCHAR(16) NOT NULL, source VARCHAR(16) NOT NULL,
                occurred_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
            );
            CREATE TABLE categories (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                name VARCHAR(64) NOT NULL, tx_type VARCHAR(16) NOT NULL, color VARCHAR(16) NOT NULL,
                is_default BOOLEAN NOT NULL DEFAULT FALSE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE merchant_classification_rules (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, normalized_merchant VARCHAR(200) NOT NULL,
                display_merchant VARCHAR(200) NOT NULL, default_title VARCHAR(200) NOT NULL,
                category_id UUID REFERENCES categories(id) ON DELETE SET NULL,
                source VARCHAR(24) NOT NULL, confidence INT NOT NULL DEFAULT 100,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                CONSTRAINT uk_merchant_class_user_type_key UNIQUE (user_id, tx_type, normalized_merchant)
            );
            CREATE TABLE bank_connections (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                provider_code VARCHAR(64) NOT NULL, bank_code VARCHAR(32) NOT NULL, bank_name VARCHAR(64) NOT NULL,
                status VARCHAR(32) NOT NULL, encrypted_credential_ref VARCHAR(500),
                auto_sync_enabled BOOLEAN NOT NULL DEFAULT FALSE, last_synced_at TIMESTAMP WITH TIME ZONE,
                last_sync_status VARCHAR(32), last_inserted_count INT NOT NULL DEFAULT 0,
                last_skipped_dup_count INT NOT NULL DEFAULT 0, failure_reason VARCHAR(500),
                is_mock BOOLEAN NOT NULL DEFAULT FALSE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE accounts (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_connection_id UUID, external_account_id VARCHAR(128), bank_code VARCHAR(32),
                name VARCHAR(100) NOT NULL, account_type VARCHAR(50) NOT NULL,
                initial_balance BIGINT NOT NULL DEFAULT 0, masked_account_number VARCHAR(64),
                is_active BOOLEAN NOT NULL DEFAULT TRUE, is_hidden BOOLEAN NOT NULL DEFAULT FALSE,
                fintech_use_num VARCHAR(128), last_synced_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE transactions (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, amount BIGINT NOT NULL, tx_date DATE NOT NULL,
                category_id UUID, account_id UUID, from_account_id UUID, to_account_id UUID,
                recurring_rule_id UUID, title VARCHAR(200) NOT NULL DEFAULT '', memo VARCHAR(4000) NOT NULL DEFAULT '',
                source_type VARCHAR(24) NOT NULL DEFAULT 'MANUAL',
                external_tx_id VARCHAR(160), import_hash VARCHAR(128),
                tx_status VARCHAR(16) NOT NULL DEFAULT 'NORMAL', original_tx_id UUID,
                category_source VARCHAR(16) NOT NULL DEFAULT 'USER', category_confidence INT NOT NULL DEFAULT 100,
                counterparty_name VARCHAR(200), balance_after BIGINT,
                payment_method VARCHAR(64) NOT NULL DEFAULT 'CASH',
                payment_method_name VARCHAR(40),
                transfer_detected BOOLEAN DEFAULT NULL,
                deleted_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE UNIQUE INDEX uk_transactions_external_id
                ON transactions(user_id, source_type, external_tx_id);
            CREATE TABLE custom_payment_methods (
                id UUID PRIMARY KEY,
                user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                code VARCHAR(64) NOT NULL,
                name VARCHAR(40) NOT NULL,
                normalized_name VARCHAR(40) NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                CONSTRAINT uk_custom_pm_user_code UNIQUE (user_id, code),
                CONSTRAINT uk_custom_pm_user_name UNIQUE (user_id, normalized_name),
                CONSTRAINT chk_custom_pm_code_prefix CHECK (code LIKE 'CUSTOM:%')
            );
            CREATE TABLE bank_payment_methods (
                id UUID PRIMARY KEY,
                user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_code VARCHAR(32) NOT NULL CHECK (bank_code IN ('KAKAOBANK', 'IBK', 'WOORI')),
                payment_method VARCHAR(64) NOT NULL DEFAULT 'CASH'
                    CHECK (
                        payment_method IN ('CASH', 'TRANSFER', 'DEBIT_CARD', 'CREDIT_CARD', 'OTHER')
                        OR payment_method LIKE 'CUSTOM:%'
                    ),
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                CONSTRAINT uk_bank_payment_methods_user_bank UNIQUE (user_id, bank_code)
            );
            CREATE TABLE notification_pairing_codes (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                code_hash VARCHAR(128) NOT NULL UNIQUE, status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
                expires_at TIMESTAMP WITH TIME ZONE NOT NULL, consumed_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
            );
            CREATE TABLE notification_devices (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                device_name VARCHAR(120) NOT NULL, platform VARCHAR(32) NOT NULL DEFAULT 'ANDROID',
                token_hash VARCHAR(128) NOT NULL UNIQUE, status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
                last_seen_at TIMESTAMP WITH TIME ZONE, revoked_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
            );
            """);
    }

    @Test
    void pairsDeviceIngestsDeduplicatesIsolatesAndRevokes() {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID userA = authService.signup(new SignupRequest("NotifA", "notif-a-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userB = authService.signup(new SignupRequest("NotifB", "notif-b-" + sfx + "@local.test", "Pass!123456")).userId();

        // 1. Issue pairing code (raw code not stored in DB)
        var issued = service.issuePairingCode(userA);
        assertNotNull(issued.pairingCode());
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_pairing_codes WHERE code_hash = ?",
            Integer.class, issued.pairingCode()
        ));

        // 2. Pair device (raw device token not stored in DB)
        var paired = service.pairDevice(new DevicePairRequest(issued.pairingCode(), "Galaxy S24"));
        assertNotNull(paired.deviceToken());
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM notification_devices WHERE token_hash = ?",
            Integer.class, paired.deviceToken()
        ));

        // 3. Pairing code is single-use
        ApiException reusedCode = assertThrows(ApiException.class,
            () -> service.pairDevice(new DevicePairRequest(issued.pairingCode(), "Other Phone")));
        assertEquals(HttpStatus.CONFLICT, reusedCode.getStatus());

        // 4. Invalid device token rejected
        ApiException badToken = assertThrows(ApiException.class,
            () -> service.ingestTransaction("wrong-token", new IngestTransactionRequest(
                "evt-0", "KAKAOBANK", "EXPENSE", 4500, LocalDate.of(2026, 12, 28), "스타벅스", ""
            )));
        assertEquals(HttpStatus.UNAUTHORIZED, badToken.getStatus());

        // 5. Ingest valid notification transaction
        var req = new IngestTransactionRequest("evt-1-" + sfx, "KAKAOBANK", "EXPENSE", 4500, LocalDate.of(2026, 12, 28), "스타벅스 강남점", "", "NORMAL", null, false);
        var res1 = service.ingestTransaction(paired.deviceToken(), req);
        assertEquals("INGESTED", res1.status());
        assertFalse(res1.duplicate());
        assertFalse(res1.needsReview());

        // 6. Duplicate eventId retry is idempotent (no duplicate row)
        var resDup = service.ingestTransaction(paired.deviceToken(), req);
        assertEquals("DUPLICATE", resDup.status());
        assertTrue(resDup.duplicate());
        assertEquals(res1.transactionId(), resDup.transactionId());

        // 7. Distinct eventId with same amount/merchant/date creates separate transaction
        var req2 = new IngestTransactionRequest("evt-2-" + sfx, "KAKAOBANK", "EXPENSE", 4500, LocalDate.of(2026, 12, 28), "스타벅스 강남점", "");
        var res2 = service.ingestTransaction(paired.deviceToken(), req2);
        assertEquals("INGESTED", res2.status());
        assertNotEquals(res1.transactionId(), res2.transactionId());

        // 7b. Optional txStatus CANCELED and CORRECTED are stored and flagged for review
        var reqCancel = new IngestTransactionRequest(
            "evt-cancel-" + sfx, "KAKAOBANK", "EXPENSE", 25000, LocalDate.of(2026, 12, 28), "쿠팡", "", "CANCELED"
        );
        var resCancel = service.ingestTransaction(paired.deviceToken(), reqCancel);
        assertEquals("INGESTED", resCancel.status());
        assertTrue(resCancel.needsReview());
        assertEquals("CANCELED", jdbc.queryForObject(
            "SELECT tx_status FROM transactions WHERE id = ?", String.class, resCancel.transactionId()
        ));

        var reqCorrected = new IngestTransactionRequest(
            "evt-corrected-" + sfx, "KAKAOBANK", "EXPENSE", 15000, LocalDate.of(2026, 12, 28), "스타벅스", "", "CORRECTED"
        );
        var resCorrected = service.ingestTransaction(paired.deviceToken(), reqCorrected);
        assertEquals("INGESTED", resCorrected.status());
        assertTrue(resCorrected.needsReview());
        assertEquals("CORRECTED", jdbc.queryForObject(
            "SELECT tx_status FROM transactions WHERE id = ?", String.class, resCorrected.transactionId()
        ));

        // 7c. Omitted txStatus defaults to NORMAL
        assertEquals("NORMAL", jdbc.queryForObject(
            "SELECT tx_status FROM transactions WHERE id = ?", String.class, res1.transactionId()
        ));

        // 7d. Invalid txStatus is rejected
        ApiException badStatus = assertThrows(ApiException.class,
            () -> service.ingestTransaction(paired.deviceToken(), new IngestTransactionRequest(
                "evt-bad-" + sfx, "KAKAOBANK", "EXPENSE", 1000, LocalDate.of(2026, 12, 28), "CU", "", "UNKNOWN"
            )));
        assertEquals(HttpStatus.BAD_REQUEST, badStatus.getStatus());

        // 8. User isolation: User B cannot revoke User A's device & sees 0 ingested tx
        assertEquals(4L, service.getStatus(userA).ingestedTransactionCount());
        assertEquals(0L, service.getStatus(userB).ingestedTransactionCount());
        assertThrows(ApiException.class, () -> service.revokeDevice(userB, paired.deviceId()));

        // 9. Revoke device -> subsequent ingest blocked
        service.revokeDevice(userA, paired.deviceId());
        ApiException revokedEx = assertThrows(ApiException.class,
            () -> service.ingestTransaction(paired.deviceToken(), new IngestTransactionRequest(
                "evt-3-" + sfx, "KAKAOBANK", "EXPENSE", 1000, LocalDate.of(2026, 12, 28), "CU", ""
            )));
        assertEquals(HttpStatus.UNAUTHORIZED, revokedEx.getStatus());
        assertEquals("DEVICE_REVOKED", revokedEx.getCode());
    }

    @Test
    void concurrentDuplicateIngestStoresSingleRowAndReturnsDuplicate() throws Exception {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID user = authService.signup(new SignupRequest("RaceUser", "race-" + sfx + "@local.test", "Pass!123456")).userId();
        var issued = service.issuePairingCode(user);
        var paired = service.pairDevice(new DevicePairRequest(issued.pairingCode(), "Galaxy Z Fold8"));

        var req = new IngestTransactionRequest(
            "evt-race-" + sfx, "KAKAOBANK", "EXPENSE", 1, LocalDate.of(2026, 12, 28), "카카오뱅크", "", "NORMAL"
        );

        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<NotificationIngestDtos.IngestTransactionResponse> f1 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return service.ingestTransaction(paired.deviceToken(), req);
            });
            Future<NotificationIngestDtos.IngestTransactionResponse> f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return service.ingestTransaction(paired.deviceToken(), req);
            });
            ready.await();
            start.countDown();

            var r1 = f1.get();
            var r2 = f2.get();
            assertEquals(r1.transactionId(), r2.transactionId());
            long ingestedCount = List.of(r1, r2).stream().filter(r -> "INGESTED".equals(r.status())).count();
            long duplicateCount = List.of(r1, r2).stream().filter(r -> "DUPLICATE".equals(r.status()) && r.duplicate()).count();
            assertEquals(1L, ingestedCount);
            assertEquals(1L, duplicateCount);
        }

        Integer rowCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM transactions WHERE user_id = ? AND source_type = 'ANDROID_NOTIFICATION' AND external_tx_id = ?",
            Integer.class, user, "evt-race-" + sfx
        );
        assertEquals(1, rowCount);

        // Non-duplicate DB error (invalid FK/NOT NULL) must propagate, never masked as DUPLICATE
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
            jdbc.update(
                "INSERT INTO transactions (id, user_id, tx_type, amount, tx_date) VALUES (?, ?, 'EXPENSE', 100, ?)",
                UUID.randomUUID(), UUID.randomUUID(), java.sql.Date.valueOf(LocalDate.of(2026, 12, 28))
            )
        );
    }

    @Test
    void bankPaymentMethodsDefaultValidateIsolateAndApplyOnlyToNewTransactions() {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID userA = authService.signup(new SignupRequest("PayA", "pay-a-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userB = authService.signup(new SignupRequest("PayB", "pay-b-" + sfx + "@local.test", "Pass!123456")).userId();

        var issuedA = service.issuePairingCode(userA);
        var pairedA = service.pairDevice(new DevicePairRequest(issuedA.pairingCode(), "Galaxy A"));
        var issuedB = service.issuePairingCode(userB);
        var pairedB = service.pairDevice(new DevicePairRequest(issuedB.pairingCode(), "Galaxy B"));

        // 1. Default list returns exactly 3 banks (KAKAOBANK, IBK, WOORI; HANA excluded) all CASH
        var defaultsA = service.listBankPaymentMethods(userA);
        assertEquals(List.of("KAKAOBANK", "IBK", "WOORI"),
            defaultsA.stream().map(NotificationIngestDtos.BankPaymentMethodDto::bankCode).toList());
        assertTrue(defaultsA.stream().allMatch(m -> "CASH".equals(m.paymentMethod())));

        // 2. Reject unsupported bank (including HANA) and invalid payment method
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.updateBankPaymentMethod(userA, "HANA", "DEBIT_CARD")).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.updateBankPaymentMethod(userA, "UNKNOWN", "CASH")).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.updateBankPaymentMethod(userA, "KAKAOBANK", "BITCOIN")).getStatus());

        // 3. Configure different payment methods per bank for User A
        service.updateBankPaymentMethod(userA, "KAKAOBANK", "DEBIT_CARD");
        service.updateBankPaymentMethod(userA, "IBK", "TRANSFER");
        service.updateBankPaymentMethod(userA, "WOORI", "CREDIT_CARD");

        var updatedA = service.listBankPaymentMethods(userA);
        assertEquals("DEBIT_CARD", updatedA.get(0).paymentMethod());
        assertEquals("TRANSFER", updatedA.get(1).paymentMethod());
        assertEquals("CREDIT_CARD", updatedA.get(2).paymentMethod());

        // 4. User B remains isolated at CASH
        var listB = service.listBankPaymentMethods(userB);
        assertTrue(listB.stream().allMatch(m -> "CASH".equals(m.paymentMethod())));

        // 5. Both INCOME and EXPENSE apply configured bank payment method
        var reqKakaoExp = new IngestTransactionRequest(
            "evt-pm-k-exp-" + sfx, "KAKAOBANK", "EXPENSE", 5000, LocalDate.of(2026, 12, 29), "카페", "", "NORMAL"
        );
        var reqKakaoInc = new IngestTransactionRequest(
            "evt-pm-k-inc-" + sfx, "KAKAOBANK", "INCOME", 10000, LocalDate.of(2026, 12, 29), "홍길동", "", "NORMAL"
        );
        var reqIbkInc = new IngestTransactionRequest(
            "evt-pm-i-inc-" + sfx, "IBK", "INCOME", 20000, LocalDate.of(2026, 12, 29), "급여", "", "NORMAL"
        );
        var reqWooriExp = new IngestTransactionRequest(
            "evt-pm-w-exp-" + sfx, "WOORI", "EXPENSE", 3000, LocalDate.of(2026, 12, 29), "편의점", "", "NORMAL"
        );
        var reqB = new IngestTransactionRequest(
            "evt-pm-b-exp-" + sfx, "KAKAOBANK", "EXPENSE", 1000, LocalDate.of(2026, 12, 29), "테스트", "", "NORMAL"
        );

        var rKakaoExp = service.ingestTransaction(pairedA.deviceToken(), reqKakaoExp);
        var rKakaoInc = service.ingestTransaction(pairedA.deviceToken(), reqKakaoInc);
        var rIbkInc = service.ingestTransaction(pairedA.deviceToken(), reqIbkInc);
        var rWooriExp = service.ingestTransaction(pairedA.deviceToken(), reqWooriExp);
        var rB = service.ingestTransaction(pairedB.deviceToken(), reqB);

        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, rKakaoExp.transactionId()));
        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, rKakaoInc.transactionId()));
        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, rIbkInc.transactionId()));
        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, rWooriExp.transactionId()));
        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, rB.transactionId()));

        // 6. Changing legacy bank payment method does not mutate existing or new ingest transactions
        service.updateBankPaymentMethod(userA, "KAKAOBANK", "OTHER");
        var rKakaoDup = service.ingestTransaction(pairedA.deviceToken(), reqKakaoExp);
        assertTrue(rKakaoDup.duplicate());
        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, rKakaoExp.transactionId()));

        var rKakaoNew = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-pm-k-new-" + sfx, "KAKAOBANK", "EXPENSE", 7000, LocalDate.of(2026, 12, 29), "식당", "", "NORMAL"
        ));
        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, rKakaoNew.transactionId()));
    }

    @Test
    void customPaymentMethodsLifecycleIsolationSnapshotsAndSafeDelete() {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID userA = authService.signup(new SignupRequest("CustomA", "custom-a-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userB = authService.signup(new SignupRequest("CustomB", "custom-b-" + sfx + "@local.test", "Pass!123456")).userId();

        var issuedA = service.issuePairingCode(userA);
        var pairedA = service.pairDevice(new DevicePairRequest(issuedA.pairingCode(), "Galaxy Custom A"));

        // 1. Input validation: blank, whitespace, >40 chars, reserved built-in name
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.createCustomPaymentMethod(userA, "")).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.createCustomPaymentMethod(userA, "   ")).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.createCustomPaymentMethod(userA, "a".repeat(41))).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
            () -> service.createCustomPaymentMethod(userA, "현금")).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
            () -> service.createCustomPaymentMethod(userA, "CASH")).getStatus());

        // 2. Create custom payment method & reject case-insensitive duplicate
        var kakaoPay = service.createCustomPaymentMethod(userA, "KakaoPay");
        assertTrue(kakaoPay.code().startsWith("CUSTOM:"));
        assertEquals("KakaoPay", kakaoPay.name());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
            () -> service.createCustomPaymentMethod(userA, "kakaopay")).getStatus());

        // 3. User isolation: User B cannot see, update, delete, or assign User A's custom method
        assertTrue(service.listCustomPaymentMethods(userB).isEmpty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> service.updateCustomPaymentMethod(userB, kakaoPay.id(), "Hacked")).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> service.deleteCustomPaymentMethod(userB, kakaoPay.id())).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.updateBankPaymentMethod(userB, "KAKAOBANK", kakaoPay.code())).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.updateBankPaymentMethod(userA, "KAKAOBANK", "CUSTOM:non-existent")).getStatus());

        // 4. Assign custom payment method to KAKAOBANK only; IBK and WOORI remain CASH
        var updatedBank = service.updateBankPaymentMethod(userA, "KAKAOBANK", kakaoPay.code());
        assertEquals(kakaoPay.code(), updatedBank.paymentMethod());
        assertEquals("KakaoPay", updatedBank.paymentMethodName());
        var banksAfter = service.listBankPaymentMethods(userA);
        assertEquals(kakaoPay.code(), banksAfter.get(0).paymentMethod());
        assertEquals("CASH", banksAfter.get(1).paymentMethod());
        assertEquals("CASH", banksAfter.get(2).paymentMethod());

        // 5. Ingest transaction now ignores legacy custom payment method (defaults to CASH/현금)
        var tx1 = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-cpm-1-" + sfx, "KAKAOBANK", "EXPENSE", 4200, LocalDate.of(2026, 12, 29), "카페", "", "NORMAL"
        ));
        assertEquals("CASH", jdbc.queryForObject(
            "SELECT payment_method FROM transactions WHERE id = ?", String.class, tx1.transactionId()));
        assertEquals("현금", jdbc.queryForObject(
            "SELECT payment_method_name FROM transactions WHERE id = ?", String.class, tx1.transactionId()));

        // 6. Rename updates legacy master without touching transactions
        var renamed = service.updateCustomPaymentMethod(userA, kakaoPay.id(), "카카오페이");
        assertEquals(kakaoPay.code(), renamed.code());
        assertEquals("카카오페이", renamed.name());
        var tx1AfterRename = ledgerService.getTransaction(userA, tx1.transactionId());
        assertEquals("현금", tx1AfterRename.paymentMethodName());

        var tx2 = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-cpm-2-" + sfx, "KAKAOBANK", "INCOME", 15000, LocalDate.of(2026, 12, 29), "환급", "", "NORMAL"
        ));
        assertEquals("현금", ledgerService.getTransaction(userA, tx2.transactionId()).paymentMethodName());

        // 7. Delete resets bank setting to CASH, blocks re-assignment, preserves historical tx snapshots
        service.deleteCustomPaymentMethod(userA, kakaoPay.id());
        assertTrue(service.listCustomPaymentMethods(userA).isEmpty());
        assertEquals("CASH", service.listBankPaymentMethods(userA).get(0).paymentMethod());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> service.updateBankPaymentMethod(userA, "KAKAOBANK", kakaoPay.code())).getStatus());

        assertEquals("현금", ledgerService.getTransaction(userA, tx1.transactionId()).paymentMethodName());
        assertEquals("현금", ledgerService.getTransaction(userA, tx2.transactionId()).paymentMethodName());
    }

    @Test
    void accountNumberAutoMatchingDisambiguatesIsolatesAndPreservesUnlinked() {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID userA = authService.signup(new SignupRequest("MatchA", "match-a-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userB = authService.signup(new SignupRequest("MatchB", "match-b-" + sfx + "@local.test", "Pass!123456")).userId();

        var issuedA = service.issuePairingCode(userA);
        var pairedA = service.pairDevice(new DevicePairRequest(issuedA.pairingCode(), "Galaxy Match"));

        // Register accounts in 자산 및 계좌 관리 (including 2 accounts in KAKAOBANK)
        var kakao1 = ledgerService.createAccount(userA, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "카카오뱅크 주거래", "입출금 통장", 100000, "KAKAOBANK", "3333-01-1234567"
        ));
        var kakao2 = ledgerService.createAccount(userA, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "카카오뱅크 세이프박스", "저축·예금", 200000, "KAKAOBANK", "3333-02-9874567"
        ));
        var ibk = ledgerService.createAccount(userA, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "IBK 급여통장", "입출금 통장", 50000, "IBK", "070-189512-02-111"
        ));
        var woori = ledgerService.createAccount(userA, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "우리 생활비", "입출금 통장", 30000, "WOORI", "1002-255-135999"
        ));
        // User B account with same number should NEVER match User A
        ledgerService.createAccount(userB, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "B 우리통장", "입출금 통장", 10000, "WOORI", "1002-255-135999"
        ));

        // 1. Account links API lists exactly 3 banks (HANA excluded)
        var links = service.listBankAccountLinks(userA);
        assertEquals(List.of("KAKAOBANK", "IBK", "WOORI"),
            links.stream().map(NotificationIngestDtos.BankAccountLinkStatusDto::bankCode).toList());
        assertEquals(2, links.get(0).matchReadyAccountCount());

        // 2. KAKAOBANK unique suffix disambiguates kakao1 vs kakao2
        var rK1 = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-am-k1-" + sfx, "KAKAOBANK", "EXPENSE", 5000, LocalDate.of(2026, 12, 29), "카페", "", "NORMAL", "1234567"
        ));
        assertEquals(kakao1.id(), ledgerService.getTransaction(userA, rK1.transactionId()).accountId());

        // 3. Ambiguous suffix ("4567" matches BOTH kakao1 and kakao2) -> saved UNLINKED (not dropped!)
        var rAmb = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-am-amb-" + sfx, "KAKAOBANK", "EXPENSE", 3000, LocalDate.of(2026, 12, 29), "편의점", "", "NORMAL", "4567"
        ));
        assertEquals("INGESTED", rAmb.status());
        assertNull(ledgerService.getTransaction(userA, rAmb.transactionId()).accountId());

        // 4. IBK masked pattern match (different separators/masking)
        var rIbk = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-am-ibk-" + sfx, "IBK", "INCOME", 10000, LocalDate.of(2026, 12, 29), "급여", "", "NORMAL", "070-1895**-02-***"
        ));
        assertEquals(ibk.id(), ledgerService.getTransaction(userA, rIbk.transactionId()).accountId());

        // 5. WOORI masked pattern match (isolated to User A)
        var rWoori = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-am-woori-" + sfx, "WOORI", "EXPENSE", 2000, LocalDate.of(2026, 12, 29), "마트", "", "NORMAL", "1002-255-135***"
        ));
        assertEquals(woori.id(), ledgerService.getTransaction(userA, rWoori.transactionId()).accountId());

        // 6. Missing account hint -> saved UNLINKED (no arbitrary fallback account!)
        var rNoHint = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-am-none-" + sfx, "KAKAOBANK", "EXPENSE", 1000, LocalDate.of(2026, 12, 29), "버스", "", "NORMAL", null
        ));
        assertNull(ledgerService.getTransaction(userA, rNoHint.transactionId()).accountId());

        // 7. Account balance reflects matched auto-collected transactions
        assertEquals(95000L, ledgerService.getAccount(userA, kakao1.id()).balance());
        assertEquals(200000L, ledgerService.getAccount(userA, kakao2.id()).balance());
        assertEquals(60000L, ledgerService.getAccount(userA, ibk.id()).balance());
        assertEquals(28000L, ledgerService.getAccount(userA, woori.id()).balance());

        // 8. Duplicate eventId retry remains idempotent
        var rDup = service.ingestTransaction(pairedA.deviceToken(), new IngestTransactionRequest(
            "evt-am-woori-" + sfx, "WOORI", "EXPENSE", 2000, LocalDate.of(2026, 12, 29), "마트", "", "NORMAL", "1002-255-135***"
        ));
        assertTrue(rDup.duplicate());
        assertEquals(rWoori.transactionId(), rDup.transactionId());

        // 9. Reject unsupported bank code (HANA) in account registration
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
            () -> ledgerService.createAccount(userA, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
                "하나통장", "입출금 통장", 0, "HANA", "111-2222-3333"
            ))).getStatus());
    }

    @Test
    void kakaoBankCardExpenseSingleActiveAccountFallbackRespectsStrictGuards() {
        String sfx = UUID.randomUUID().toString().substring(0, 8);
        UUID userSingle = authService.signup(new SignupRequest("FbSingle", "fb-single-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userZero = authService.signup(new SignupRequest("FbZero", "fb-zero-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userMulti = authService.signup(new SignupRequest("FbMulti", "fb-multi-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userNotReady = authService.signup(new SignupRequest("FbNotReady", "fb-notready-" + sfx + "@local.test", "Pass!123456")).userId();
        UUID userOther = authService.signup(new SignupRequest("FbOther", "fb-other-" + sfx + "@local.test", "Pass!123456")).userId();

        String tokSingle = service.pairDevice(new DevicePairRequest(service.issuePairingCode(userSingle).pairingCode(), "DevSingle")).deviceToken();
        String tokZero = service.pairDevice(new DevicePairRequest(service.issuePairingCode(userZero).pairingCode(), "DevZero")).deviceToken();
        String tokMulti = service.pairDevice(new DevicePairRequest(service.issuePairingCode(userMulti).pairingCode(), "DevMulti")).deviceToken();
        String tokNotReady = service.pairDevice(new DevicePairRequest(service.issuePairingCode(userNotReady).pairingCode(), "DevNotReady")).deviceToken();

        // userSingle: 1 active match-ready KAKAOBANK account + 1 inactive KAKAOBANK account + 1 active IBK account
        var kakaoSingle = ledgerService.createAccount(userSingle, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "카카오 주거래", "입출금 통장", 100000, "KAKAOBANK", "3333-01-1234567"
        ));
        var kakaoInactive = ledgerService.createAccount(userSingle, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "카카오 비활성", "입출금 통장", 50000, "KAKAOBANK", "3333-02-7654321"
        ));
        jdbc.update("UPDATE accounts SET is_active = FALSE WHERE id = ?", kakaoInactive.id());
        ledgerService.createAccount(userSingle, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "IBK 단일", "입출금 통장", 50000, "IBK", "070-111111-02-222"
        ));

        // userOther: separate active KAKAOBANK account (must never leak into userZero or userSingle)
        ledgerService.createAccount(userOther, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "타인 카카오", "입출금 통장", 90000, "KAKAOBANK", "3333-09-9999999"
        ));

        // userMulti: 2 active match-ready KAKAOBANK accounts
        ledgerService.createAccount(userMulti, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "카카오1", "입출금 통장", 10000, "KAKAOBANK", "3333-01-1114567"
        ));
        ledgerService.createAccount(userMulti, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "카카오2", "입출금 통장", 20000, "KAKAOBANK", "3333-02-2224567"
        ));

        // userNotReady: 1 active KAKAOBANK account, but fewer than 4 visible digits (not matchReady)
        ledgerService.createAccount(userNotReady, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest(
            "카카오 미완성", "입출금 통장", 30000, "KAKAOBANK", "***-**-123"
        ));

        // 1) Fallback SUCCESS: KAKAOBANK + EXPENSE + transferDetected=FALSE + maskedAccountHint=null
        var r1 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-1-" + sfx, "KAKAOBANK", "EXPENSE", 7120, LocalDate.of(2026, 12, 31), "카드결제가맹점", "", "NORMAL", null, false
        ));
        assertEquals(kakaoSingle.id(), ledgerService.getTransaction(userSingle, r1.transactionId()).accountId());

        // 2) Fallback SUCCESS: maskedAccountHint blank
        var r2 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-2-" + sfx, "KAKAOBANK", "EXPENSE", 3500, LocalDate.of(2026, 12, 31), "편의점", "", "NORMAL", "   ", false
        ));
        assertEquals(kakaoSingle.id(), ledgerService.getTransaction(userSingle, r2.transactionId()).accountId());

        // 3) Reject: KAKAOBANK + INCOME
        var r3 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-3-" + sfx, "KAKAOBANK", "INCOME", 10000, LocalDate.of(2026, 12, 31), "입금자", "", "NORMAL", null, false
        ));
        assertNull(ledgerService.getTransaction(userSingle, r3.transactionId()).accountId());

        // 4) Reject: other bank (IBK) + EXPENSE
        var r4 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-4-" + sfx, "IBK", "EXPENSE", 4000, LocalDate.of(2026, 12, 31), "카페", "", "NORMAL", null, false
        ));
        assertNull(ledgerService.getTransaction(userSingle, r4.transactionId()).accountId());

        // 5) Reject: transferDetected = TRUE
        var r5 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-5-" + sfx, "KAKAOBANK", "EXPENSE", 5000, LocalDate.of(2026, 12, 31), "이체상대", "", "NORMAL", null, true
        ));
        assertNull(ledgerService.getTransaction(userSingle, r5.transactionId()).accountId());

        // 6) Reject: transferDetected = null
        var r6 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-6-" + sfx, "KAKAOBANK", "EXPENSE", 6000, LocalDate.of(2026, 12, 31), "미확인결제", "", "NORMAL", null, null
        ));
        assertNull(ledgerService.getTransaction(userSingle, r6.transactionId()).accountId());

        // 7) & 13) Reject: 0 active KAKAOBANK accounts (userOther's account must be excluded)
        var r7 = service.ingestTransaction(tokZero, new IngestTransactionRequest(
            "evt-fb-7-" + sfx, "KAKAOBANK", "EXPENSE", 7120, LocalDate.of(2026, 12, 31), "카드결제가맹점", "", "NORMAL", null, false
        ));
        assertNull(ledgerService.getTransaction(userZero, r7.transactionId()).accountId());

        // 8) Reject: 2 active KAKAOBANK accounts
        var r8 = service.ingestTransaction(tokMulti, new IngestTransactionRequest(
            "evt-fb-8-" + sfx, "KAKAOBANK", "EXPENSE", 7120, LocalDate.of(2026, 12, 31), "카드결제가맹점", "", "NORMAL", null, false
        ));
        assertNull(ledgerService.getTransaction(userMulti, r8.transactionId()).accountId());

        // 9) Reject: 1 active KAKAOBANK account but not matchReady (< 4 visible digits)
        var r9 = service.ingestTransaction(tokNotReady, new IngestTransactionRequest(
            "evt-fb-9-" + sfx, "KAKAOBANK", "EXPENSE", 7120, LocalDate.of(2026, 12, 31), "카드결제가맹점", "", "NORMAL", null, false
        ));
        assertNull(ledgerService.getTransaction(userNotReady, r9.transactionId()).accountId());

        // 10) Existing hint match preserved
        var r10 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-10-" + sfx, "KAKAOBANK", "EXPENSE", 2000, LocalDate.of(2026, 12, 31), "커피", "", "NORMAL", "1234567", false
        ));
        assertEquals(kakaoSingle.id(), ledgerService.getTransaction(userSingle, r10.transactionId()).accountId());

        // 11) Hint present but UNMATCHED -> null, NO fallback
        var r11 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-11-" + sfx, "KAKAOBANK", "EXPENSE", 2100, LocalDate.of(2026, 12, 31), "커피", "", "NORMAL", "9999999", false
        ));
        assertNull(ledgerService.getTransaction(userSingle, r11.transactionId()).accountId());

        // 12) Hint present and AMBIGUOUS (userMulti) -> null, NO fallback
        var r12 = service.ingestTransaction(tokMulti, new IngestTransactionRequest(
            "evt-fb-12-" + sfx, "KAKAOBANK", "EXPENSE", 2200, LocalDate.of(2026, 12, 31), "커피", "", "NORMAL", "4567", false
        ));
        assertNull(ledgerService.getTransaction(userMulti, r12.transactionId()).accountId());

        // 13b) Hint matching another user's account -> null, NO fallback
        var r13 = service.ingestTransaction(tokSingle, new IngestTransactionRequest(
            "evt-fb-13-" + sfx, "KAKAOBANK", "EXPENSE", 2300, LocalDate.of(2026, 12, 31), "커피", "", "NORMAL", "9999999", false
        ));
        assertNull(ledgerService.getTransaction(userSingle, r13.transactionId()).accountId());
    }
}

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
            CREATE TABLE categories (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                name VARCHAR(64) NOT NULL, tx_type VARCHAR(16) NOT NULL, color VARCHAR(16) NOT NULL,
                is_default BOOLEAN NOT NULL DEFAULT FALSE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE accounts (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_connection_id UUID, external_account_id VARCHAR(128),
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
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE UNIQUE INDEX uk_transactions_external_id
                ON transactions(user_id, source_type, external_tx_id);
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
        var req = new IngestTransactionRequest("evt-1-" + sfx, "KAKAOBANK", "EXPENSE", 4500, LocalDate.of(2026, 12, 28), "스타벅스 강남점", "");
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
}

package com.mymoney;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.LoginRequest;
import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import com.mymoney.bank.BankSyncService;
import com.mymoney.classification.MerchantClassificationService;
import com.mymoney.common.ApiException;
import com.mymoney.ledger.LedgerDtos.AccountUpsertRequest;
import com.mymoney.ledger.LedgerDtos.BudgetUpsertRequest;
import com.mymoney.ledger.LedgerDtos.TransactionCreateRequest;
import com.mymoney.ledger.LedgerDtos.TransactionUpdateRequest;
import com.mymoney.ledger.LedgerService;
import com.mymoney.notification.NotificationIngestDtos.DevicePairRequest;
import com.mymoney.notification.NotificationIngestDtos.IngestTransactionRequest;
import com.mymoney.notification.NotificationIngestDtos.IngestTransactionResponse;
import com.mymoney.notification.NotificationIngestService;
import com.mymoney.policy.PolicyDtos.ConsentSubmissionDto;
import com.mymoney.policy.PolicyService;
import com.mymoney.policy.RetentionCleanupService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 격리된 비운영 Oracle 테스트 인스턴스 전용 통합 검증 테스트.
 * 기본 {@code ./gradlew test}에서는 {@code @Tag("oracle-integration")}으로 자동 제외된다.
 * 전용 {@code ./gradlew oracleIntegrationTest} 및 명시적 {@code ORACLE_ISOLATED_TEST_*} 환경변수 없이는 실행되지 않으며,
 * localhost / 127.0.0.1 / FREEPDB1 / MY_MONEY_APP 설정은 fail-closed로 차단한다.
 */
@Tag("oracle-integration")
@SpringBootTest
@ActiveProfiles("test")
class OracleIntegrationTest {

    @DynamicPropertySource
    static void registerIsolatedOracleDataSource(DynamicPropertyRegistry registry) {
        OracleTestIsolationGuard.IsolatedOracleConfig cfg = OracleTestIsolationGuard.validateFromEnv();
        registry.add("spring.datasource.url", cfg::url);
        registry.add("spring.datasource.username", cfg::username);
        registry.add("spring.datasource.password", cfg::password);
        registry.add("spring.datasource.driver-class-name", () -> "oracle.jdbc.OracleDriver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.locations", () -> "classpath:db/migration/oracle");
        registry.add("spring.flyway.clean-disabled", () -> "true");
        registry.add("spring.flyway.validate-on-migrate", () -> "true");
        registry.add("app.bank.mock-enabled", () -> "true");
    }

    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired DataSource dataSource;
    @Autowired AuthService authService;
    @Autowired LedgerService ledgerService;
    @Autowired BankSyncService bankSyncService;
    @Autowired NotificationIngestService notificationIngestService;
    @Autowired PolicyService policyService;
    @Autowired RetentionCleanupService retentionCleanupService;
    @Autowired MerchantClassificationService merchantClassificationService;

    @Test
    void fullOracleMigrationAndIntegrationFlow() throws Exception {
        // 1. Context & Flyway schema verification
        String currentUser = jdbcTemplate.queryForObject("SELECT USER FROM DUAL", String.class);
        String currentPdb = jdbcTemplate.queryForObject("SELECT SYS_CONTEXT('USERENV','CON_NAME') FROM DUAL", String.class);
        String expectedUser = OracleTestIsolationGuard.validateFromEnv().username().toUpperCase(java.util.Locale.ROOT);
        assertEquals(expectedUser, currentUser);
        assertNotEquals("MY_MONEY_APP", currentUser);
        assertNotEquals("FREEPDB1", currentPdb);

        Integer tableCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM USER_TABLES", Integer.class);
        assertNotNull(tableCount);
        assertTrue(tableCount >= 15, "Expected at least 15 app tables, found " + tableCount);

        Integer flywayCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM \"flyway_schema_history\" WHERE \"success\" = 1",
            Integer.class
        );
        assertNotNull(flywayCount);
        assertTrue(flywayCount >= 1);

        // Unique test users (never touch any pre-existing data)
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "ora-a-" + suffix + "@mymoney.local";
        String emailB = "ora-b-" + suffix + "@mymoney.local";
        String pw = "TestPass!" + suffix;

        UUID aId = null;
        UUID bId = null;
        try {
            // 2. Auth: signup, one-time email verify, login, refresh rotation & reuse detection
            var signupA = authService.signup(new SignupRequest("오라클A", emailA, pw));
            var signupB = authService.signup(new SignupRequest("오라클B", emailB, pw));
            aId = signupA.userId();
            bId = signupB.userId();
            final UUID userA = aId;
            final UUID userB = bId;

            assertNotNull(signupA.devVerificationToken());
            authService.verifyEmail(signupA.devVerificationToken());
            assertThrows(ApiException.class, () -> authService.verifyEmail(signupA.devVerificationToken()));
            var loginA = authService.login(new LoginRequest(emailA, pw, "OracleIT"));
            assertTrue(loginA.response().user().emailVerified());
            assertNotNull(loginA.response().accessToken());

            var rotated = authService.refresh(loginA.rawRefreshToken());
            assertNotEquals(loginA.rawRefreshToken(), rotated.rawRefreshToken());
            assertThrows(ApiException.class, () -> authService.refresh(loginA.rawRefreshToken()));
            assertThrows(ApiException.class, () -> authService.refresh(rotated.rawRefreshToken()));

            // 3. Accounts & balance calculation
            var accExtra = ledgerService.createAccount(aId, new AccountUpsertRequest("테스트 통장", "입출금 통장", 100000));
            UUID catA = ledgerService.listCategories(aId).get(0).id();

            // 4. Transactions: CRUD, empty title/memo -> "", Korean memo round-trip, hash preservation
            var txEmpty = ledgerService.createTransaction(aId, new TransactionCreateRequest(
                "EXPENSE", 5000, LocalDate.of(2026, 12, 20), catA, accExtra.id(), null, null,
                "", "", "MANUAL", null, null
            ));
            assertEquals("", txEmpty.title());
            assertEquals("", txEmpty.memo());

            var txKo = ledgerService.createTransaction(aId, new TransactionCreateRequest(
                "EXPENSE", 15000, LocalDate.of(2026, 12, 21), catA, accExtra.id(), null, null,
                "한글 점심 식사", "강남역 김치찌개", "EXCEL_IMPORT", "ext-" + suffix, "hash-" + suffix
            ));
            assertEquals("한글 점심 식사", txKo.title());
            assertEquals("강남역 김치찌개", txKo.memo());
            assertEquals(80000L, ledgerService.getAccount(aId, accExtra.id()).balance());

            var updated = ledgerService.updateTransaction(aId, txKo.id(), new TransactionUpdateRequest(
                null, 20000L, null, null, null, null, null, "한글 점심 수정", null
            ));
            assertEquals("hash-" + suffix, updated.importHash());
            assertEquals("ext-" + suffix, updated.externalTxId());
            assertEquals(75000L, ledgerService.getAccount(aId, accExtra.id()).balance());

            // 5. Partial unique index tests (multiple NULL allowed, duplicate non-NULL blocked)
            var txNull2 = ledgerService.createTransaction(aId, new TransactionCreateRequest(
                "EXPENSE", 1000, LocalDate.of(2026, 12, 21), catA, accExtra.id(), null, null,
                "NULL 해시 2", null, "MANUAL", null, null
            ));
            assertNotNull(txNull2.id());

            assertThrows(DuplicateKeyException.class, () ->
                ledgerService.createTransaction(userA, new TransactionCreateRequest(
                    "EXPENSE", 1000, LocalDate.of(2026, 12, 21), catA, accExtra.id(), null, null,
                    "중복 해시", "", "EXCEL_IMPORT", null, "hash-" + suffix
                ))
            );
            assertThrows(DuplicateKeyException.class, () ->
                ledgerService.createTransaction(userA, new TransactionCreateRequest(
                    "EXPENSE", 1000, LocalDate.of(2026, 12, 21), catA, accExtra.id(), null, null,
                    "중복 외부ID", "", "EXCEL_IMPORT", "ext-" + suffix, null
                ))
            );

            // 6. Budgets (NULL category)
            var budget = ledgerService.saveMonthBudget(userA, new BudgetUpsertRequest("2026-12", 500000));
            assertEquals(500000L, budget.amount());
            assertThrows(DuplicateKeyException.class, () ->
                jdbcTemplate.update(
                    "INSERT INTO budgets (id, user_id, year_month, category_id, amount) VALUES (?, ?, '2026-12', NULL, 100000)",
                    UUID.randomUUID().toString(), userA.toString()
                )
            );

            // 7. Mock Bank Sync + encrypted token round-trip + disconnect
            var conn = bankSyncService.connectMock(userA, "KAKAOBANK");
            bankSyncService.storeEncryptedTokens(userA, conn.id(), "raw-secret-access", "raw-secret-refresh",
                java.time.Instant.now().plusSeconds(3600), "login inquiry");
            String storedEnc = jdbcTemplate.queryForObject(
                "SELECT access_token_enc FROM bank_connections WHERE id = ?",
                String.class,
                conn.id().toString()
            );
            assertNotNull(storedEnc);
            assertNotEquals("raw-secret-access", storedEnc, "OAuth token must be encrypted at rest");

            var log = bankSyncService.runManualSync(userA, conn.id());
            assertEquals("SUCCESS", log.status());
            assertTrue(log.isMock());
            assertFalse(bankSyncService.listLogs(userA, conn.id(), "ALL").isEmpty());

            bankSyncService.disconnect(userA, conn.id());
            assertTrue(bankSyncService.listConnections(userA).isEmpty());

            // 8. User A/B isolation
            assertThrows(ApiException.class, () -> ledgerService.getTransaction(userB, txKo.id()));
            assertThrows(ApiException.class, () -> ledgerService.deleteTransaction(userB, txKo.id()));
            assertThrows(ApiException.class, () -> ledgerService.getAccount(userB, accExtra.id()));

            // 9. Account hide/unhide + CANCELED tx excluded from balance + USER category preservation
            var hiddenAcc = ledgerService.setAccountHidden(userA, accExtra.id(), true);
            assertTrue(hiddenAcc.isHidden());
            var unhiddenAcc = ledgerService.setAccountHidden(userA, accExtra.id(), false);
            assertFalse(unhiddenAcc.isHidden());

            long balanceBeforeCancel = ledgerService.getAccount(userA, accExtra.id()).balance();
            jdbcTemplate.update(
                "UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ? AND user_id = ?",
                txKo.id().toString(), userA.toString()
            );
            assertEquals(balanceBeforeCancel + 20000L, ledgerService.getAccount(userA, accExtra.id()).balance());

            jdbcTemplate.update(
                "UPDATE transactions SET category_source = 'AUTO', category_confidence = 85 WHERE id = ? AND user_id = ?",
                txEmpty.id().toString(), userA.toString()
            );
            UUID anotherCat = ledgerService.listCategories(userA).get(1).id();
            var catUpdated = ledgerService.updateTransaction(userA, txEmpty.id(), new TransactionUpdateRequest(
                null, null, null, anotherCat, null, null, null, null, null
            ));
            assertEquals("USER", catUpdated.categorySource());
            assertEquals(100, catUpdated.categoryConfidence());

            // 10. Superseded CORRECTED transaction must not be double-counted in balance
            long balBeforeCorrection = ledgerService.getAccount(userA, accExtra.id()).balance();
            var origTx = ledgerService.createTransaction(userA, new TransactionCreateRequest(
                "EXPENSE", 10000, LocalDate.of(2026, 12, 22), catA, accExtra.id(), null, null,
                "원거래", "", "MANUAL", null, null
            ));
            assertEquals(balBeforeCorrection - 10000L, ledgerService.getAccount(userA, accExtra.id()).balance());
            jdbcTemplate.update(
                "UPDATE transactions SET tx_status = 'CORRECTED' WHERE id = ? AND user_id = ?",
                origTx.id().toString(), userA.toString()
            );
            jdbcTemplate.update(
                """
                INSERT INTO transactions (id, user_id, tx_type, amount, tx_date, category_id, account_id, title, memo, source_type, tx_status, original_tx_id, category_source, category_confidence)
                VALUES (?, ?, 'EXPENSE', 12000, ?, ?, ?, '정정 거래', '', 'MANUAL', 'NORMAL', ?, 'USER', 100)
                """,
                UUID.randomUUID().toString(), userA.toString(),
                java.sql.Date.valueOf(LocalDate.of(2026, 12, 22)),
                catA.toString(), accExtra.id().toString(), origTx.id().toString()
            );
            assertEquals(balBeforeCorrection - 12000L, ledgerService.getAccount(userA, accExtra.id()).balance());

            // 11. Delete transaction check
            ledgerService.deleteTransaction(userA, txNull2.id());

            // 12. Phase 7-9: Manual creation vs Bank Sync ingestion, status integrity, dedup, USER category preservation
            assertEquals("NORMAL", txEmpty.txStatus());
            assertNull(txEmpty.originalTxId());

            var bankConnA = bankSyncService.connectMock(userA, "KAKAOBANK");
            var bankConnB = bankSyncService.connectMock(userB, "KAKAOBANK");
            var syncAccA = ledgerService.createAccount(userA, new AccountUpsertRequest("연동 테스트 계좌", "입출금 통장", 200000));
            jdbcTemplate.update(
                "UPDATE accounts SET bank_connection_id = ?, external_account_id = ? WHERE id = ? AND user_id = ?",
                bankConnA.id().toString(), "ext-acc-" + suffix, syncAccA.id().toString(), userA.toString()
            );

            // Ingest NORMAL auto-classified tx + uncertain tx
            String extOrigId = "bank-orig-" + suffix;
            String extUncertainId = "bank-unc-" + suffix;
            var res1 = bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                new ExternalTransactionDto(
                    extOrigId, LocalDate.of(2026, 12, 23), "EXPENSE", 15000,
                    "스타벅스 강남점", "아메리카노", "NORMAL", null, "스타벅스 강남점", 185000L, "ext-acc-" + suffix
                ),
                new ExternalTransactionDto(
                    extUncertainId, LocalDate.of(2026, 12, 23), "EXPENSE", 5000,
                    "알수없는거래처", "", "NORMAL", null, "알수없는거래처", 180000L, "ext-acc-" + suffix
                )
            ));
            assertEquals(2, res1.inserted());
            assertEquals(0, res1.skippedDuplicates());
            assertEquals(180000L, ledgerService.getAccount(userA, syncAccA.id()).balance());

            var origDto = ledgerService.listTransactions(userA, null, null, null, null, null, syncAccA.id(), null).stream()
                .filter(t -> extOrigId.equals(t.externalTxId())).findFirst().orElseThrow();
            var uncDto = ledgerService.listTransactions(userA, null, null, null, null, null, syncAccA.id(), null).stream()
                .filter(t -> extUncertainId.equals(t.externalTxId())).findFirst().orElseThrow();
            assertEquals("BANK_API", origDto.sourceType());
            assertEquals("NORMAL", origDto.txStatus());
            assertEquals("AUTO", origDto.categorySource());
            assertTrue(origDto.categoryConfidence() >= 90);
            assertTrue(uncDto.categoryConfidence() < 75, "Uncertain tx should have low confidence (needsReview)");

            // User overrides category -> USER preserved on re-sync
            UUID userChosenCat = ledgerService.listCategories(userA).get(0).id();
            var userEdited = ledgerService.updateTransaction(userA, origDto.id(), new TransactionUpdateRequest(
                null, null, null, userChosenCat, null, null, null, null, null
            ));
            assertEquals("USER", userEdited.categorySource());

            var resDup = bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                new ExternalTransactionDto(
                    extOrigId, LocalDate.of(2026, 12, 23), "EXPENSE", 15000,
                    "스타벅스 강남점", "아메리카노", "NORMAL", null, "스타벅스 강남점", 185000L, "ext-acc-" + suffix
                )
            ));
            assertEquals(0, resDup.inserted());
            assertEquals(1, resDup.skippedDuplicates());
            var afterResync = ledgerService.getTransaction(userA, origDto.id());
            assertEquals("USER", afterResync.categorySource());
            assertEquals(userChosenCat, afterResync.categoryId());

            // Ingest CORRECTED tx referencing original -> original superseded, balance not double-counted
            String extCorrId = "bank-corr-" + suffix;
            var resCorr = bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                new ExternalTransactionDto(
                    extCorrId, LocalDate.of(2026, 12, 23), "EXPENSE", 12000,
                    "스타벅스 강남점 정정", "금액 정정", "CORRECTED", extOrigId, "스타벅스 강남점", 183000L, "ext-acc-" + suffix
                )
            ));
            assertEquals(1, resCorr.inserted());
            // Balance: 200000 - 5000 (uncertain) - 12000 (corrected) = 183000 (orig 15000 superseded)
            assertEquals(183000L, ledgerService.getAccount(userA, syncAccA.id()).balance());
            var corrDto = ledgerService.listTransactions(userA, null, null, null, null, null, syncAccA.id(), null).stream()
                .filter(t -> extCorrId.equals(t.externalTxId())).findFirst().orElseThrow();
            assertEquals("CORRECTED", corrDto.txStatus());
            assertEquals(origDto.id(), corrDto.originalTxId());

            // Re-sync CORRECTED tx -> skipped, relation preserved
            var resCorrDup = bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                new ExternalTransactionDto(
                    extCorrId, LocalDate.of(2026, 12, 23), "EXPENSE", 12000,
                    "스타벅스 강남점 정정", "금액 정정", "CORRECTED", extOrigId, "스타벅스 강남점", 183000L, "ext-acc-" + suffix
                )
            ));
            assertEquals(0, resCorrDup.inserted());
            assertEquals(1, resCorrDup.skippedDuplicates());
            assertEquals(origDto.id(), ledgerService.getTransaction(userA, corrDto.id()).originalTxId());

            // Ingest CANCELED tx -> excluded from balance, duplicate skipped
            String extCancId = "bank-canc-" + suffix;
            var resCanc = bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                new ExternalTransactionDto(
                    extCancId, LocalDate.of(2026, 12, 23), "EXPENSE", 99000,
                    "결제 취소", "승인 취소", "CANCELED", null, "취소가맹점", 183000L, "ext-acc-" + suffix
                )
            ));
            assertEquals(1, resCanc.inserted());
            assertEquals(183000L, ledgerService.getAccount(userA, syncAccA.id()).balance());
            var resCancDup = bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                new ExternalTransactionDto(
                    extCancId, LocalDate.of(2026, 12, 23), "EXPENSE", 99000,
                    "결제 취소", "승인 취소", "CANCELED", null, "취소가맹점", 183000L, "ext-acc-" + suffix
                )
            ));
            assertEquals(0, resCancDup.inserted());
            assertEquals(1, resCancDup.skippedDuplicates());

            // Integrity checks: self-reference, non-existent original, cross-user original
            assertThrows(ApiException.class, () ->
                bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                    new ExternalTransactionDto(
                        "self-" + suffix, LocalDate.of(2026, 12, 24), "EXPENSE", 1000,
                        "자기참조", "", "CORRECTED", "self-" + suffix, "테스트", null, "ext-acc-" + suffix
                    )
                ))
            );
            assertThrows(ApiException.class, () ->
                bankSyncService.ingestExternalTransactions(userA, bankConnA.id(), "KAKAOBANK", List.of(
                    new ExternalTransactionDto(
                        "missing-" + suffix, LocalDate.of(2026, 12, 24), "EXPENSE", 1000,
                        "없는원거래", "", "CORRECTED", "does-not-exist-" + suffix, "테스트", null, "ext-acc-" + suffix
                    )
                ))
            );
            assertThrows(ApiException.class, () ->
                bankSyncService.ingestExternalTransactions(userB, bankConnB.id(), "KAKAOBANK", List.of(
                    new ExternalTransactionDto(
                        "cross-" + suffix, LocalDate.of(2026, 12, 24), "EXPENSE", 1000,
                        "타사용자참조", "", "CORRECTED", extOrigId, "테스트", null, null
                    )
                ))
            );

            bankSyncService.disconnect(userA, bankConnA.id());
            bankSyncService.disconnect(userB, bankConnB.id());

            // 13. Phase 8-3 Hardening: Real Oracle independent 2-Connection lock competition & owner verification
            var lockConn = bankSyncService.connectMock(userA, "KAKAOBANK");
            jdbcTemplate.update(
                "UPDATE bank_connections SET is_mock = 0, token_expires_at = ? WHERE id = ? AND user_id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), lockConn.id().toString(), userA.toString()
            );
            UUID ownerA = UUID.randomUUID();
            UUID ownerB = UUID.randomUUID();

            try (Connection cA = dataSource.getConnection(); Connection cB = dataSource.getConnection()) {
                cA.setAutoCommit(false);
                cB.setAutoCommit(false);

                // Connection A acquires lock and COMMITS immediately (Tx 1)
                int aClaim;
                try (PreparedStatement ps = cA.prepareStatement(
                    "UPDATE bank_connections SET token_refresh_lock_until = ?, token_refresh_lock_owner = ? "
                        + "WHERE id = ? AND user_id = ? AND (token_refresh_lock_until IS NULL OR token_refresh_lock_until < CURRENT_TIMESTAMP)"
                )) {
                    ps.setTimestamp(1, Timestamp.from(Instant.now().plusSeconds(60)));
                    ps.setString(2, ownerA.toString());
                    ps.setString(3, lockConn.id().toString());
                    ps.setString(4, userA.toString());
                    aClaim = ps.executeUpdate();
                }
                cA.commit();
                assertEquals(1, aClaim, "Connection A must acquire lock");

                // Connection B sees committed lock and IMMEDIATELY gets 0 rows (no blocking, no duplicate refresh)
                int bBlocked;
                try (PreparedStatement ps = cB.prepareStatement(
                    "UPDATE bank_connections SET token_refresh_lock_until = ?, token_refresh_lock_owner = ? "
                        + "WHERE id = ? AND user_id = ? AND (token_refresh_lock_until IS NULL OR token_refresh_lock_until < CURRENT_TIMESTAMP)"
                )) {
                    ps.setTimestamp(1, Timestamp.from(Instant.now().plusSeconds(60)));
                    ps.setString(2, ownerB.toString());
                    ps.setString(3, lockConn.id().toString());
                    ps.setString(4, userA.toString());
                    bBlocked = ps.executeUpdate();
                }
                cB.commit();
                assertEquals(0, bBlocked, "Connection B must be rejected while A holds committed lock");

                // Simulate A's lease expiring -> B steals lock with ownerB
                try (PreparedStatement ps = cA.prepareStatement(
                    "UPDATE bank_connections SET token_refresh_lock_until = ? WHERE id = ? AND token_refresh_lock_owner = ?"
                )) {
                    ps.setTimestamp(1, Timestamp.from(Instant.now().minusSeconds(10)));
                    ps.setString(2, lockConn.id().toString());
                    ps.setString(3, ownerA.toString());
                    ps.executeUpdate();
                }
                cA.commit();

                int bTakeover;
                try (PreparedStatement ps = cB.prepareStatement(
                    "UPDATE bank_connections SET token_refresh_lock_until = ?, token_refresh_lock_owner = ? "
                        + "WHERE id = ? AND user_id = ? AND (token_refresh_lock_until IS NULL OR token_refresh_lock_until < CURRENT_TIMESTAMP)"
                )) {
                    ps.setTimestamp(1, Timestamp.from(Instant.now().plusSeconds(60)));
                    ps.setString(2, ownerB.toString());
                    ps.setString(3, lockConn.id().toString());
                    ps.setString(4, userA.toString());
                    bTakeover = ps.executeUpdate();
                }
                cB.commit();
                assertEquals(1, bTakeover, "Connection B must acquire expired lock");

                // Late A tries to release B's lock using ownerA -> MUST affect 0 rows
                int aLateRelease;
                try (PreparedStatement ps = cA.prepareStatement(
                    "UPDATE bank_connections SET token_refresh_lock_until = NULL, token_refresh_lock_owner = NULL "
                        + "WHERE id = ? AND user_id = ? AND token_refresh_lock_owner = ?"
                )) {
                    ps.setString(1, lockConn.id().toString());
                    ps.setString(2, userA.toString());
                    ps.setString(3, ownerA.toString());
                    aLateRelease = ps.executeUpdate();
                }
                cA.commit();
                assertEquals(0, aLateRelease, "Expired ownerA must NOT release ownerB's active lock");

                // Verify ownerB still owns lock
                String curOwner = jdbcTemplate.queryForObject(
                    "SELECT token_refresh_lock_owner FROM bank_connections WHERE id = ?",
                    String.class, lockConn.id().toString()
                );
                assertEquals(ownerB.toString(), curOwner);

                // B releases its own lock cleanly -> lock columns NULL
                int bRelease;
                try (PreparedStatement ps = cB.prepareStatement(
                    "UPDATE bank_connections SET token_refresh_lock_until = NULL, token_refresh_lock_owner = NULL "
                        + "WHERE id = ? AND user_id = ? AND token_refresh_lock_owner = ?"
                )) {
                    ps.setString(1, lockConn.id().toString());
                    ps.setString(2, userA.toString());
                    ps.setString(3, ownerB.toString());
                    bRelease = ps.executeUpdate();
                }
                cB.commit();
                assertEquals(1, bRelease);
            }
            assertNull(jdbcTemplate.queryForObject(
                "SELECT token_refresh_lock_owner FROM bank_connections WHERE id = ?",
                String.class, lockConn.id().toString()
            ));
            bankSyncService.disconnect(userA, lockConn.id());
        } finally {
            if (aId != null) authService.deleteUser(aId, pw);
            if (bId != null) authService.deleteUser(bId, pw);
        }
    }

    @Test
    void notificationIdempotencyOnRealOracle() throws Exception {
        String currentUser = jdbcTemplate.queryForObject("SELECT USER FROM DUAL", String.class);
        String currentPdb = jdbcTemplate.queryForObject("SELECT SYS_CONTEXT('USERENV','CON_NAME') FROM DUAL", String.class);
        String expectedUser = OracleTestIsolationGuard.validateFromEnv().username().toUpperCase(java.util.Locale.ROOT);
        assertEquals(expectedUser, currentUser);
        assertNotEquals("MY_MONEY_APP", currentUser);
        assertNotEquals("FREEPDB1", currentPdb);

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "ora-idem-a-" + suffix + "@mymoney.local";
        String emailB = "ora-idem-b-" + suffix + "@mymoney.local";
        String pw = "IdemPass!" + suffix;

        UUID aId = null;
        UUID bId = null;
        try {
            aId = authService.signup(new SignupRequest("IdemA", emailA, pw)).userId();
            bId = authService.signup(new SignupRequest("IdemB", emailB, pw)).userId();

            var codeA = notificationIngestService.issuePairingCode(aId);
            var devA = notificationIngestService.pairDevice(new DevicePairRequest(codeA.pairingCode(), "OracleTest-A"));
            var codeB = notificationIngestService.issuePairingCode(bId);
            var devB = notificationIngestService.pairDevice(new DevicePairRequest(codeB.pairingCode(), "OracleTest-B"));

            String extSeq = "ora-seq-" + suffix;
            var reqSeq = new IngestTransactionRequest(
                extSeq, "KAKAOBANK", "EXPENSE", 1, LocalDate.of(2026, 12, 28), "테스트가맹점", "", "NORMAL"
            );

            // S1. Sequential duplicate external_tx_id -> INGESTED then DUPLICATE, same txId, 1 row
            var s1a = notificationIngestService.ingestTransaction(devA.deviceToken(), reqSeq);
            var s1b = notificationIngestService.ingestTransaction(devA.deviceToken(), reqSeq);
            assertEquals("INGESTED", s1a.status());
            assertEquals("DUPLICATE", s1b.status());
            assertTrue(s1b.duplicate());
            assertEquals(s1a.transactionId(), s1b.transactionId());
            assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE user_id = ? AND source_type = 'ANDROID_NOTIFICATION' AND external_tx_id = ?",
                Integer.class, aId.toString(), extSeq
            ));

            // S2. Concurrent duplicate external_tx_id -> exactly 1 row, 1 INGESTED + 1 DUPLICATE
            String extRace = "ora-race-" + suffix;
            var reqRace = new IngestTransactionRequest(
                extRace, "KAKAOBANK", "EXPENSE", 1, LocalDate.of(2026, 12, 28), "테스트가맹점", "", "NORMAL"
            );
            var start = new CountDownLatch(1);
            var ready = new CountDownLatch(2);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Future<IngestTransactionResponse> f1 = pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return notificationIngestService.ingestTransaction(devA.deviceToken(), reqRace);
                });
                Future<IngestTransactionResponse> f2 = pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return notificationIngestService.ingestTransaction(devA.deviceToken(), reqRace);
                });
                ready.await();
                start.countDown();
                var r1 = f1.get();
                var r2 = f2.get();
                assertEquals(r1.transactionId(), r2.transactionId());
                assertEquals(1L, List.of(r1, r2).stream().filter(r -> "INGESTED".equals(r.status())).count());
                assertEquals(1L, List.of(r1, r2).stream().filter(r -> "DUPLICATE".equals(r.status()) && r.duplicate()).count());
            }
            assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE user_id = ? AND source_type = 'ANDROID_NOTIFICATION' AND external_tx_id = ?",
                Integer.class, aId.toString(), extRace
            ));

            // S3. Distinct external_tx_id with identical amount/date/merchant -> separate row allowed
            String extOther = "ora-other-" + suffix;
            var s3 = notificationIngestService.ingestTransaction(devA.deviceToken(), new IngestTransactionRequest(
                extOther, "KAKAOBANK", "EXPENSE", 1, LocalDate.of(2026, 12, 28), "테스트가맹점", "", "NORMAL"
            ));
            assertEquals("INGESTED", s3.status());
            assertNotEquals(s1a.transactionId(), s3.transactionId());
            assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE user_id = ? AND source_type = 'ANDROID_NOTIFICATION'",
                Integer.class, aId.toString()
            ));

            // S4. Different user with identical external_tx_id -> isolated & stored separately
            var s4 = notificationIngestService.ingestTransaction(devB.deviceToken(), reqSeq);
            assertEquals("INGESTED", s4.status());
            assertNotEquals(s1a.transactionId(), s4.transactionId());
            assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE user_id = ? AND source_type = 'ANDROID_NOTIFICATION' AND external_tx_id = ?",
                Integer.class, bId.toString(), extSeq
            ));
        } finally {
            if (aId != null) authService.deleteUser(aId, pw);
            if (bId != null) authService.deleteUser(bId, pw);
        }
    }

    @Test
    void v12UserConsentsPolicyAndRetentionOnOracle() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String pw = "OracleV12Test!1";
        String emailA = "ora-v12-a-" + suffix + "@example.com";
        String emailB = "ora-v12-b-" + suffix + "@example.com";
        String nullLogEmail = "ora-v12-null-" + suffix + "@example.com";
        UUID aId = null;
        UUID bId = null;
        UUID cascadeUserId = null;

        try {
            // A. user_consents table exists and constraints reject invalid values
            assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM USER_TABLES WHERE TABLE_NAME = 'USER_CONSENTS'", Integer.class
            ));

            var userA = authService.signup(new SignupRequest("OraV12A", emailA, pw));
            var userB = authService.signup(new SignupRequest("OraV12B", emailB, pw));
            aId = userA.userId();
            bId = userB.userId();
            final UUID faId = aId;
            final UUID fbId = bId;

            assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO user_consents (id, user_id, consent_code, policy_version, action, source) VALUES (?, ?, 'INVALID_CODE', '1.0', 'AGREED', 'SIGNUP')",
                UUID.randomUUID().toString(), faId.toString()
            ));
            assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO user_consents (id, user_id, consent_code, policy_version, action, source) VALUES (?, ?, 'TERMS_OF_SERVICE', '1.0', 'INVALID_ACT', 'SIGNUP')",
                UUID.randomUUID().toString(), faId.toString()
            ));
            assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO user_consents (id, user_id, consent_code, policy_version, action, source) VALUES (?, ?, 'TERMS_OF_SERVICE', '1.0', 'AGREED', 'INVALID_SRC')",
                UUID.randomUUID().toString(), faId.toString()
            ));
            assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO user_consents (id, user_id, consent_code, policy_version, action, source) VALUES (?, ?, 'TERMS_OF_SERVICE', '1.0', 'AGREED', 'SIGNUP')",
                UUID.randomUUID().toString(), UUID.randomUUID().toString()
            ));

            // B. PolicyService concurrency (separate connections/transactions exercising SELECT ... FOR UPDATE on Oracle)
            var validConsents = List.of(
                new ConsentSubmissionDto(PolicyService.CODE_TERMS, "1.0", "AGREED"),
                new ConsentSubmissionDto(PolicyService.CODE_PRIVACY, "1.0", "AGREED")
            );
            var ready = new CountDownLatch(4);
            var start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(4)) {
                Future<?> f1 = pool.submit(() -> { ready.countDown(); start.await(); policyService.recordConsents(faId, "RECONSENT", validConsents); return null; });
                Future<?> f2 = pool.submit(() -> { ready.countDown(); start.await(); policyService.recordConsents(faId, "RECONSENT", validConsents); return null; });
                Future<?> f3 = pool.submit(() -> { ready.countDown(); start.await(); policyService.recordConsents(fbId, "RECONSENT", validConsents); return null; });
                Future<?> f4 = pool.submit(() -> { ready.countDown(); start.await(); policyService.recordConsents(fbId, "RECONSENT", validConsents); return null; });
                ready.await();
                start.countDown();
                f1.get(); f2.get(); f3.get(); f4.get();
            }
            assertEquals(2, policyService.getUserConsents(aId).history().size());
            assertEquals(2, policyService.getUserConsents(bId).history().size());

            // Sequential duplicate AGREED is idempotent
            policyService.recordConsents(aId, "SETTINGS", validConsents);
            assertEquals(2, policyService.getUserConsents(aId).history().size());

            // Required withdrawal rejected
            assertThrows(ApiException.class, () -> policyService.recordConsents(faId, "SETTINGS", List.of(
                new ConsentSubmissionDto(PolicyService.CODE_TERMS, "1.0", "WITHDRAWN")
            )));

            // Cascade delete check on a dedicated temporary user
            var casUser = authService.signup(new SignupRequest("OraCas", "ora-cas-" + suffix + "@example.com", pw));
            cascadeUserId = casUser.userId();
            policyService.recordConsents(cascadeUserId, "RECONSENT", validConsents);
            Instant pastWithdrawn = Instant.now().minus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.MILLIS);
            jdbcTemplate.update(
                "INSERT INTO user_consents (id, user_id, consent_code, policy_version, action, source, occurred_at, created_at) VALUES (?, ?, ?, '1.0', 'WITHDRAWN', 'SETTINGS', ?, ?)",
                UUID.randomUUID().toString(), cascadeUserId.toString(), PolicyService.CODE_TERMS,
                Timestamp.from(pastWithdrawn), Timestamp.from(pastWithdrawn)
            );
            policyService.recordConsents(cascadeUserId, "RECONSENT", validConsents);
            assertEquals(3, policyService.getUserConsents(cascadeUserId).history().size());
            authService.deleteUser(cascadeUserId, pw);
            assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_consents WHERE user_id = ?", Integer.class, cascadeUserId.toString()
            ));
            cascadeUserId = null;

            // C. RetentionCleanupService: Email send logs (89d keep, exact 90d keep, 91d delete, NULL user_id delete, >500 batch)
            Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
            jdbcTemplate.update("DELETE FROM email_verification_send_logs WHERE email IN (?, ?)", emailA, emailB);
            UUID log89 = UUID.randomUUID();
            UUID log90 = UUID.randomUUID();
            UUID log91 = UUID.randomUUID();
            UUID logNull = UUID.randomUUID();
            insertSendLog(log89, aId, emailA, now.minus(Duration.ofDays(89)));
            insertSendLog(log90, aId, emailA, now.minus(Duration.ofDays(90)));
            insertSendLog(log91, aId, emailA, now.minus(Duration.ofDays(91)));
            insertSendLog(logNull, null, nullLogEmail, now.minus(Duration.ofDays(95)));
            for (int i = 0; i < 503; i++) {
                insertSendLog(UUID.randomUUID(), aId, emailA, now.minus(Duration.ofDays(100)));
            }
            int purgedLogs = retentionCleanupService.purgeOldEmailSendLogs(now, 500);
            assertEquals(505, purgedLogs);
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_verification_send_logs WHERE id = ?", Integer.class, log89.toString()));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_verification_send_logs WHERE id = ?", Integer.class, log90.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_verification_send_logs WHERE id = ?", Integer.class, log91.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_verification_send_logs WHERE id = ?", Integer.class, logNull.toString()));
            assertEquals(0, retentionCleanupService.purgeOldEmailSendLogs(now, 500));

            // D. RetentionCleanupService: Trash transactions (active keep, 29d keep, exact 30d delete, 31d delete, original_tx_id detach, >500 batch)
            UUID activeId = UUID.randomUUID();
            UUID trash29Id = UUID.randomUUID();
            UUID trash30Id = UUID.randomUUID();
            UUID trash31Id = UUID.randomUUID();
            insertOraTx(activeId, aId, null);
            insertOraTx(trash29Id, aId, now.minus(Duration.ofDays(29)));
            insertOraTx(trash30Id, aId, now.minus(Duration.ofDays(30)));
            insertOraTx(trash31Id, aId, now.minus(Duration.ofDays(31)));
            jdbcTemplate.update("UPDATE transactions SET original_tx_id = ? WHERE id = ?", trash30Id.toString(), activeId.toString());
            for (int i = 0; i < 503; i++) {
                insertOraTx(UUID.randomUUID(), aId, now.minus(Duration.ofDays(40)));
            }
            int purgedTx = retentionCleanupService.purgeExpiredTrashTransactions(now, 500);
            assertEquals(505, purgedTx);
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, activeId.toString()));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, trash29Id.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, trash30Id.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, trash31Id.toString()));
            assertNull(jdbcTemplate.queryForObject("SELECT original_tx_id FROM transactions WHERE id = ?", String.class, activeId.toString()));
            assertEquals(0, retentionCleanupService.purgeExpiredTrashTransactions(now, 500));

            // E. Manual permanent delete guards & original_tx_id detach
            UUID manualOrigId = UUID.randomUUID();
            UUID manualChildId = UUID.randomUUID();
            insertOraTx(manualOrigId, aId, now.minus(Duration.ofDays(1)));
            insertOraTx(manualChildId, aId, null);
            jdbcTemplate.update("UPDATE transactions SET original_tx_id = ? WHERE id = ?", manualOrigId.toString(), manualChildId.toString());
            // Active & cross-user rejected
            assertThrows(ApiException.class, () -> ledgerService.permanentlyDeleteTransaction(faId, manualChildId));
            assertThrows(ApiException.class, () -> ledgerService.permanentlyDeleteTransaction(fbId, manualOrigId));
            // Valid manual permanent delete detaches reference
            ledgerService.permanentlyDeleteTransaction(faId, manualOrigId);
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, manualOrigId.toString()));
            assertNull(jdbcTemplate.queryForObject("SELECT original_tx_id FROM transactions WHERE id = ?", String.class, manualChildId.toString()));

            // F. Verification tokens & Refresh tokens retention cleanup on Oracle
            UUID vtActive = UUID.randomUUID();
            UUID vt29 = UUID.randomUUID();
            UUID vt30 = UUID.randomUUID();
            UUID vt31 = UUID.randomUUID();
            insertOraVerificationToken(vtActive, aId, "EMAIL_VERIFY", now.plus(Duration.ofDays(1)), null);
            insertOraVerificationToken(vt29, aId, "EMAIL_VERIFY", now.minus(Duration.ofDays(29)), null);
            insertOraVerificationToken(vt30, aId, "EMAIL_VERIFY", now.minus(Duration.ofDays(30)), now.minus(Duration.ofDays(30)));
            insertOraVerificationToken(vt31, aId, "PASSWORD_RESET", now.minus(Duration.ofDays(31)), null);
            for (int i = 0; i < 503; i++) {
                insertOraVerificationToken(UUID.randomUUID(), aId, "EMAIL_VERIFY", now.minus(Duration.ofDays(40)), null);
            }
            assertEquals(505, retentionCleanupService.purgeExpiredVerificationTokens(now, 500));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, vtActive.toString()));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, vt29.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, vt30.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, vt31.toString()));
            assertEquals(0, retentionCleanupService.purgeExpiredVerificationTokens(now, 500));

            UUID rtFam = UUID.randomUUID();
            UUID rtActive = UUID.randomUUID();
            UUID rtRev29Exp40 = UUID.randomUUID();
            UUID rtRev40Exp29 = UUID.randomUUID();
            UUID rtExp30 = UUID.randomUUID();
            UUID rtRev30Exp31 = UUID.randomUUID();
            insertOraRefreshToken(rtActive, aId, rtFam, now.plus(Duration.ofDays(10)), null, null);
            insertOraRefreshToken(rtRev29Exp40, aId, rtFam, now.minus(Duration.ofDays(40)), now.minus(Duration.ofDays(29)), null);
            insertOraRefreshToken(rtRev40Exp29, aId, rtFam, now.minus(Duration.ofDays(29)), now.minus(Duration.ofDays(40)), null);
            insertOraRefreshToken(rtExp30, aId, rtFam, now.minus(Duration.ofDays(30)), null, rtActive);
            insertOraRefreshToken(rtRev30Exp31, aId, rtFam, now.minus(Duration.ofDays(31)), now.minus(Duration.ofDays(30)), null);
            for (int i = 0; i < 503; i++) {
                insertOraRefreshToken(UUID.randomUUID(), aId, rtFam, now.minus(Duration.ofDays(45)), now.minus(Duration.ofDays(45)), null);
            }
            assertEquals(505, retentionCleanupService.purgeExpiredRefreshTokens(now, 500));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rtActive.toString()));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rtRev29Exp40.toString()));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rtRev40Exp29.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rtExp30.toString()));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rtRev30Exp31.toString()));
            assertEquals(0, retentionCleanupService.purgeExpiredRefreshTokens(now, 500));
        } finally {
            jdbcTemplate.update("DELETE FROM email_verification_send_logs WHERE email = ?", nullLogEmail);
            if (cascadeUserId != null) authService.deleteUser(cascadeUserId, pw);
            if (aId != null) authService.deleteUser(aId, pw);
            if (bId != null) authService.deleteUser(bId, pw);
        }
    }

    @Test
    void v13MerchantClassificationRulesOnOracle() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String pw = "OracleV13Test!1";
        UUID aId = null;
        UUID bId = null;
        UUID casId = null;

        try {
            // 1. Table exists
            assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM USER_TABLES WHERE TABLE_NAME = 'MERCHANT_CLASSIFICATION_RULES'", Integer.class
            ));

            var userA = authService.signup(new SignupRequest("OraV13A", "ora-v13-a-" + suffix + "@example.com", pw));
            var userB = authService.signup(new SignupRequest("OraV13B", "ora-v13-b-" + suffix + "@example.com", pw));
            aId = userA.userId();
            bId = userB.userId();
            final UUID faId = aId;
            final UUID fbId = bId;

            UUID catA = jdbcTemplate.queryForObject(
                "SELECT id FROM categories WHERE user_id = ? AND tx_type = 'EXPENSE' AND name = '식비'",
                UUID.class, aId.toString()
            );
            UUID catB = jdbcTemplate.queryForObject(
                "SELECT id FROM categories WHERE user_id = ? AND tx_type = 'EXPENSE' AND name = '쇼핑'",
                UUID.class, bId.toString()
            );
            UUID tempCat = UUID.randomUUID();
            jdbcTemplate.update(
                "INSERT INTO categories (id, user_id, name, tx_type, color, is_default) VALUES (?, ?, '임시카테고리', 'EXPENSE', '#112233', 0)",
                tempCat.toString(), aId.toString()
            );

            // 2-4. INSERT/SELECT USER, AI, RULE sources
            jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_user', 'm_user', 't_user', ?, 'USER', 100)",
                UUID.randomUUID().toString(), aId.toString(), catA.toString()
            );
            jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_ai', 'm_ai', 't_ai', ?, 'AI', 90)",
                UUID.randomUUID().toString(), aId.toString(), catA.toString()
            );
            jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_rule', 'm_rule', 't_rule', ?, 'RULE', 85)",
                UUID.randomUUID().toString(), aId.toString(), catA.toString()
            );
            assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ?", Integer.class, aId.toString()
            ));

            // 5. UNIQUE constraint violation
            assertThrows(DuplicateKeyException.class, () -> jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_user', 'm_user', 'dup', ?, 'USER', 100)",
                UUID.randomUUID().toString(), faId.toString(), catA.toString()
            ));

            // 6. CHECK constraint violation (source & confidence)
            assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_bad', 'm_bad', 'bad', ?, 'INVALID', 100)",
                UUID.randomUUID().toString(), faId.toString(), catA.toString()
            ));

            // 7-8. Invalid user_id / category_id FK rejected
            assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_fk1', 'm_fk1', 'fk', ?, 'USER', 100)",
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), catA.toString()
            ));
            assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_fk2', 'm_fk2', 'fk', ?, 'USER', 100)",
                UUID.randomUUID().toString(), faId.toString(), UUID.randomUUID().toString()
            ));

            // 9. Category delete -> category_id SET NULL
            UUID ruleWithTempCat = UUID.randomUUID();
            jdbcTemplate.update(
                "INSERT INTO merchant_classification_rules (id, user_id, tx_type, normalized_merchant, display_merchant, default_title, category_id, source, confidence) VALUES (?, ?, 'EXPENSE', 'm_setnull', 'm_setnull', 'sn', ?, 'USER', 100)",
                ruleWithTempCat.toString(), aId.toString(), tempCat.toString()
            );
            jdbcTemplate.update("DELETE FROM categories WHERE id = ?", tempCat.toString());
            assertNull(jdbcTemplate.queryForObject(
                "SELECT category_id FROM merchant_classification_rules WHERE id = ?", String.class, ruleWithTempCat.toString()
            ));

            // 10. User delete -> CASCADE
            var casUser = authService.signup(new SignupRequest("OraV13Cas", "ora-v13-cas-" + suffix + "@example.com", pw));
            casId = casUser.userId();
            UUID casCat = jdbcTemplate.queryForObject(
                "SELECT id FROM categories WHERE user_id = ? AND tx_type = 'EXPENSE' AND name = '식비'",
                UUID.class, casId.toString()
            );
            merchantClassificationService.learnFromUserUpdate(casId, "EXPENSE", "캐스케이드상점", "캐스케이드상점 결제", casCat);
            assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ?", Integer.class, casId.toString()
            ));
            authService.deleteUser(casId, pw);
            assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ?", Integer.class, casId.toString()
            ));
            casId = null;

            // 11-12. Cross-user isolation & same merchant different users
            merchantClassificationService.learnFromUserUpdate(bId, "EXPENSE", "m_user", "B결제", catB);
            assertEquals(catA.toString(), jdbcTemplate.queryForObject(
                "SELECT category_id FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant = 'm_user'",
                String.class, aId.toString()
            ));
            assertEquals(catB.toString(), jdbcTemplate.queryForObject(
                "SELECT category_id FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant = 'm_user'",
                String.class, bId.toString()
            ));

            // 13. Concurrent learnFromUserUpdate for same merchant & user -> single row
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Future<?> f1 = pool.submit(() -> { ready.countDown(); start.await(); merchantClassificationService.learnFromUserUpdate(faId, "EXPENSE", "동시상점 강남점", "동시상점 결제", catA); return null; });
                Future<?> f2 = pool.submit(() -> { ready.countDown(); start.await(); merchantClassificationService.learnFromUserUpdate(faId, "EXPENSE", "동시상점 판교점", "동시상점 결제", catA); return null; });
                ready.await();
                start.countDown();
                f1.get();
                f2.get();
            }
            assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant = '동시상점'",
                Integer.class, aId.toString()
            ));
        } finally {
            if (casId != null) authService.deleteUser(casId, pw);
            if (aId != null) authService.deleteUser(aId, pw);
            if (bId != null) authService.deleteUser(bId, pw);
        }
    }

    private void insertOraVerificationToken(UUID id, UUID userId, String type, Instant expiresAt, Instant usedAt) {
        jdbcTemplate.update(
            "INSERT INTO verification_tokens (id, user_id, token_type, token_hash, expires_at, used_at) VALUES (?, ?, ?, ?, ?, ?)",
            id.toString(), userId.toString(), type, "ovt_" + id.toString().replace("-", ""),
            Timestamp.from(expiresAt), usedAt == null ? null : Timestamp.from(usedAt)
        );
    }

    private void insertOraRefreshToken(UUID id, UUID userId, UUID familyId, Instant expiresAt, Instant revokedAt, UUID replacedBy) {
        jdbcTemplate.update(
            "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, device_label, expires_at, revoked_at, replaced_by) VALUES (?, ?, ?, ?, 'OracleIT', ?, ?, ?)",
            id.toString(), userId.toString(), "ort_" + id.toString().replace("-", ""), familyId.toString(),
            Timestamp.from(expiresAt), revokedAt == null ? null : Timestamp.from(revokedAt), replacedBy == null ? null : replacedBy.toString()
        );
    }

    private void insertSendLog(UUID id, UUID userId, String email, Instant createdAt) {
        jdbcTemplate.update(
            "INSERT INTO email_verification_send_logs (id, user_id, email, client_ip, send_type, status, created_at) VALUES (?, ?, ?, '127.0.0.1', 'EMAIL_VERIFY', 'SENT', ?)",
            id.toString(), userId == null ? null : userId.toString(), email, Timestamp.from(createdAt)
        );
    }

    private void insertOraTx(UUID id, UUID userId, Instant deletedAt) {
        jdbcTemplate.update(
            "INSERT INTO transactions (id, user_id, tx_type, amount, tx_date, title, memo, source_type, deleted_at) VALUES (?, ?, 'EXPENSE', 1000, ?, 'ora-v12-test', '', 'MANUAL', ?)",
            id.toString(), userId.toString(), java.sql.Date.valueOf(LocalDate.now()), deletedAt == null ? null : Timestamp.from(deletedAt)
        );
    }
}

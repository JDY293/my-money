package com.mymoney;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.LoginRequest;
import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import com.mymoney.bank.BankSyncService;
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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 실제 로컬 Oracle Database 26ai Free (FREEPDB1 / MY_MONEY_APP) 통합 검증 테스트.
 * ORACLE_DB_PASSWORD 환경변수가 설정된 환경에서만 실행된다.
 * 테스트가 생성한 고유 테스트 사용자 데이터만 ON DELETE CASCADE로 정리한다.
 */
@SpringBootTest
@ActiveProfiles({"local", "test"})
@EnabledIfEnvironmentVariable(named = "ORACLE_DB_PASSWORD", matches = ".+")
class OracleIntegrationTest {

    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired DataSource dataSource;
    @Autowired AuthService authService;
    @Autowired LedgerService ledgerService;
    @Autowired BankSyncService bankSyncService;
    @Autowired NotificationIngestService notificationIngestService;

    @Test
    void fullOracleMigrationAndIntegrationFlow() throws Exception {
        // 1. Context & Flyway schema verification
        String currentUser = jdbcTemplate.queryForObject("SELECT USER FROM DUAL", String.class);
        String currentPdb = jdbcTemplate.queryForObject("SELECT SYS_CONTEXT('USERENV','CON_NAME') FROM DUAL", String.class);
        assertEquals("MY_MONEY_APP", currentUser);
        assertEquals("FREEPDB1", currentPdb);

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
        assertEquals("MY_MONEY_APP", currentUser);
        assertEquals("FREEPDB1", currentPdb);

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
}

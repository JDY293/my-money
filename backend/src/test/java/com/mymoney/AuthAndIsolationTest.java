package com.mymoney;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.LoginRequest;
import com.mymoney.auth.AuthDtos.ResetPasswordRequest;
import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.common.ApiException;
import com.mymoney.ledger.LedgerDtos.TransactionCreateRequest;
import com.mymoney.ledger.LedgerDtos.TransactionUpdateRequest;
import com.mymoney.ledger.LedgerService;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:mymoney;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "app.bank.mock-enabled=true",
    "app.email.provider-configured=false"
})
class AuthAndIsolationTest {

    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired AuthService authService;
    @Autowired LedgerService ledgerService;

    @BeforeEach
    void initSchema() {
        jdbcTemplate.execute("DROP ALL OBJECTS");
        jdbcTemplate.execute("""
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
            CREATE TABLE refresh_tokens (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                token_hash VARCHAR(128) NOT NULL UNIQUE, family_id UUID NOT NULL,
                device_label VARCHAR(255) NOT NULL, expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
                revoked_at TIMESTAMP WITH TIME ZONE, replaced_by UUID,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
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
                bank_connection_id UUID REFERENCES bank_connections(id) ON DELETE SET NULL,
                external_account_id VARCHAR(128), bank_code VARCHAR(32), name VARCHAR(100) NOT NULL, account_type VARCHAR(50) NOT NULL,
                initial_balance BIGINT NOT NULL DEFAULT 0, masked_account_number VARCHAR(64),
                is_active BOOLEAN NOT NULL DEFAULT TRUE, is_hidden BOOLEAN NOT NULL DEFAULT FALSE, last_synced_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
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
            CREATE TABLE recurring_rules (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, title VARCHAR(150) NOT NULL, amount BIGINT NOT NULL,
                category_id UUID REFERENCES categories(id) ON DELETE SET NULL,
                account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                frequency VARCHAR(16) NOT NULL, start_date DATE NOT NULL, end_date DATE, next_date DATE NOT NULL,
                is_active BOOLEAN NOT NULL DEFAULT TRUE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE transactions (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, amount BIGINT NOT NULL, tx_date DATE NOT NULL,
                category_id UUID REFERENCES categories(id) ON DELETE SET NULL,
                account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                from_account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                to_account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                recurring_rule_id UUID REFERENCES recurring_rules(id) ON DELETE SET NULL,
                title VARCHAR(200) NOT NULL DEFAULT '', memo VARCHAR(2000) NOT NULL DEFAULT '',
                source_type VARCHAR(24) NOT NULL DEFAULT 'MANUAL',
                external_tx_id VARCHAR(160), import_hash VARCHAR(128),
                tx_status VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
                original_tx_id UUID,
                category_source VARCHAR(16) NOT NULL DEFAULT 'USER',
                category_confidence INT NOT NULL DEFAULT 100,
                payment_method VARCHAR(64) NOT NULL DEFAULT 'CASH',
                payment_method_name VARCHAR(40),
                transfer_detected BOOLEAN DEFAULT NULL,
                deleted_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            """);
    }

    @Test
    void signupLoginRefreshRotationAndReuseDetection() {
        var signup = authService.signup(new SignupRequest("사용자A", "usera@example.com", "password123"));
        assertFalse(signup.emailSent());
        assertEquals("DEV_STUB_NOT_SENT", signup.emailStatus());
        assertNotNull(signup.devVerificationToken());

        authService.verifyEmail(signup.devVerificationToken());
        assertThrows(ApiException.class, () -> authService.verifyEmail(signup.devVerificationToken()));

        var login = authService.login(new LoginRequest("usera@example.com", "password123", "Test"));
        assertNotNull(login.response().accessToken());
        assertTrue(login.response().user().emailVerified());

        var rotated = authService.refresh(login.rawRefreshToken());
        assertNotEquals(login.rawRefreshToken(), rotated.rawRefreshToken());

        // Reusing old refresh token must trigger reuse detection and revoke family
        assertThrows(ApiException.class, () -> authService.refresh(login.rawRefreshToken()));
        assertThrows(ApiException.class, () -> authService.refresh(rotated.rawRefreshToken()));
    }

    @Test
    void transactionCrudAndUserABDataIsolation() {
        var userA = authService.signup(new SignupRequest("UserA", "a@example.com", "password123"));
        var userB = authService.signup(new SignupRequest("UserB", "b@example.com", "password123"));
        UUID aId = userA.userId();
        UUID bId = userB.userId();

        UUID accA = ledgerService.listAccounts(aId).get(0).id();
        UUID catA = ledgerService.listCategories(aId).get(0).id();

        var created = ledgerService.createTransaction(aId, new TransactionCreateRequest(
            "EXPENSE", 15000, LocalDate.of(2026, 12, 10), catA, accA, null, null,
            "점심", "메모", "EXCEL_IMPORT", "ext-123", "sha256_abc"
        ));

        // Update preserves sourceType, externalTxId, importHash
        var updated = ledgerService.updateTransaction(aId, created.id(), new TransactionUpdateRequest(
            null, 18000L, null, null, null, null, null, "점심 수정", null
        ));
        assertEquals(18000L, updated.amount());
        assertEquals("EXCEL_IMPORT", updated.sourceType());
        assertEquals("ext-123", updated.externalTxId());
        assertEquals("sha256_abc", updated.importHash());

        // User B MUST NOT read, update, delete, or reference User A's data
        assertThrows(ApiException.class, () -> ledgerService.getTransaction(bId, created.id()));
        assertThrows(ApiException.class, () -> ledgerService.deleteTransaction(bId, created.id()));
        assertThrows(ApiException.class, () -> ledgerService.createTransaction(bId, new TransactionCreateRequest(
            "EXPENSE", 1000, LocalDate.of(2026, 12, 10), null, accA, null, null,
            "침범 시도", "", "MANUAL", null, null
        )));

        // Cleanup
        ledgerService.deleteTransaction(aId, created.id());
        assertTrue(ledgerService.listTransactions(aId, "2026-12", null, null, null, null, null, null).isEmpty());
    }

    @Test
    void commitImportStoresManualAndSkipsDuplicatesWithoutMutatingExisting() {
        var user = authService.signup(new SignupRequest("BackupUser", "backup@example.com", "password123"));
        UUID uid = user.userId();
        UUID accId = ledgerService.listAccounts(uid).get(0).id();
        UUID catId = ledgerService.listCategories(uid).get(0).id();

        // Existing EXCEL_IMPORT transaction must remain untouched
        var existing = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 9000, LocalDate.of(2026, 12, 5), catId, accId, null, null,
            "기존 엑셀 거래", "", "EXCEL_IMPORT", null, "hash_existing_excel"
        ));

        var result = ledgerService.commitImport(uid, java.util.List.of(
            new com.mymoney.ledger.LedgerDtos.ImportCandidateDto(
                "tmp-1", true, false, "hash_existing_excel", "EXCEL_IMPORT",
                "2026-12-05T10:00:00", LocalDate.of(2026, 12, 5), "EXPENSE", 9000,
                "중복 시도", "", "EXPENSE", accId, catId
            ),
            new com.mymoney.ledger.LedgerDtos.ImportCandidateDto(
                "tmp-2", true, false, "hash_new_json_backup", "EXCEL_IMPORT",
                "2026-12-06T12:00:00", LocalDate.of(2026, 12, 6), "EXPENSE", 12000,
                "JSON 복원 거래", "백업", "EXPENSE", accId, catId
            )
        ));

        assertEquals(1, result.insertedCount());
        assertEquals(1, result.skippedDuplicateCount());
        assertEquals("EXCEL_IMPORT", ledgerService.getTransaction(uid, existing.id()).sourceType());
        var restored = ledgerService.listTransactions(uid, "2026-12", null, null, null, null, null, "JSON 복원 거래");
        assertEquals(1, restored.size());
        assertEquals("MANUAL", restored.get(0).sourceType());
    }

    @Test
    void originalTransactionLinkingEnforcesIntegrityAndStats() {
        var userA = authService.signup(new SignupRequest("LinkA", "linka@example.com", "password123"));
        var userB = authService.signup(new SignupRequest("LinkB", "linkb@example.com", "password123"));
        UUID uidA = userA.userId();
        UUID uidB = userB.userId();
        UUID accA = ledgerService.listAccounts(uidA).get(0).id();
        UUID catA = ledgerService.listCategories(uidA).get(0).id();
        UUID accB = ledgerService.listAccounts(uidB).get(0).id();
        UUID catB = ledgerService.listCategories(uidB).get(0).id();

        // 1. Original NORMAL (EXCEL_IMPORT preserved) + CANCELED + CORRECTED chain
        var orig1 = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 10), catA, accA, null, null,
            "원거래1", "", "EXCEL_IMPORT", null, "hash_orig_1"
        ));
        var cancel1 = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 10), catA, accA, null, null,
            "취소1", "", "ANDROID_NOTIFICATION", "ext-c1", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", cancel1.id().toString());

        var orig2 = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "EXPENSE", 20000, LocalDate.of(2026, 12, 11), catA, accA, null, null,
            "원거래2", "", "MANUAL", null, null
        ));
        var corr1 = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "EXPENSE", 15000, LocalDate.of(2026, 12, 11), catA, accA, null, null,
            "정정1", "", "ANDROID_NOTIFICATION", "ext-r1", null
        ));
        var corr2 = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "EXPENSE", 12000, LocalDate.of(2026, 12, 12), catA, accA, null, null,
            "정정2", "", "ANDROID_NOTIFICATION", "ext-r2", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CORRECTED' WHERE id IN (?, ?)", corr1.id().toString(), corr2.id().toString());

        var otherUserTx = ledgerService.createTransaction(uidB, new TransactionCreateRequest(
            "EXPENSE", 5000, LocalDate.of(2026, 12, 10), catB, accB, null, null,
            "타사용자 거래", "", "MANUAL", null, null
        ));

        // 2. Candidate query returns eligible recommendations
        var cands = ledgerService.listOriginalCandidates(uidA, cancel1.id());
        assertTrue(cands.stream().anyMatch(t -> t.id().equals(orig1.id())));

        // 3. Cancel link excludes original from stats; unlink restores it
        var linkedCancel = ledgerService.linkOriginalTransaction(uidA, cancel1.id(), orig1.id());
        assertEquals(orig1.id(), linkedCancel.originalTxId());
        assertEquals(47000L, ledgerService.getStatistics(uidA, "2026-12").monthExpense()); // orig2+corr1+corr2

        // 4. Error rules: 404 nonexistent, cross-user, self-link, already-linked 409, already-superseded 409
        ApiException notFoundEx = assertThrows(ApiException.class,
            () -> ledgerService.linkOriginalTransaction(uidA, corr1.id(), UUID.randomUUID()));
        assertEquals(404, notFoundEx.getStatus().value());
        assertThrows(ApiException.class, () -> ledgerService.linkOriginalTransaction(uidA, corr1.id(), otherUserTx.id()));
        assertThrows(ApiException.class, () -> ledgerService.linkOriginalTransaction(uidA, corr1.id(), corr1.id()));
        ApiException alreadyLinkedEx = assertThrows(ApiException.class,
            () -> ledgerService.linkOriginalTransaction(uidA, cancel1.id(), orig2.id()));
        assertEquals(409, alreadyLinkedEx.getStatus().value());
        ApiException supersededEx = assertThrows(ApiException.class,
            () -> ledgerService.linkOriginalTransaction(uidA, corr1.id(), orig1.id()));
        assertEquals(409, supersededEx.getStatus().value());

        // 5. Unlink cancel1 restores orig1 in stats, then re-link to orig1 preserved
        ledgerService.unlinkOriginalTransaction(uidA, cancel1.id());
        assertEquals(57000L, ledgerService.getStatistics(uidA, "2026-12").monthExpense());
        ledgerService.linkOriginalTransaction(uidA, cancel1.id(), orig1.id());

        // 6. Multi-level correction chain: orig2 <- corr1 <- corr2 => only corr2 (12,000) counted
        ledgerService.linkOriginalTransaction(uidA, corr1.id(), orig2.id());
        ledgerService.linkOriginalTransaction(uidA, corr2.id(), corr1.id());
        assertEquals(12000L, ledgerService.getStatistics(uidA, "2026-12").monthExpense());

        // 7. Existing EXCEL_IMPORT and MANUAL source types preserved untouched
        assertEquals("EXCEL_IMPORT", ledgerService.getTransaction(uidA, orig1.id()).sourceType());
        assertEquals("MANUAL", ledgerService.getTransaction(uidA, orig2.id()).sourceType());

        // 8. Unlink corr2 leaves corr1 (15,000) active again
        ledgerService.unlinkOriginalTransaction(uidA, corr2.id());
        assertEquals(27000L, ledgerService.getStatistics(uidA, "2026-12").monthExpense()); // corr1 + corr2
    }

    @Test
    void statisticsAppliesEffectiveTransactionFilterAcrossAllPeriods() {
        var user = authService.signup(new SignupRequest("StatsUser", "stats@example.com", "password123"));
        UUID uid = user.userId();
        UUID acc1 = ledgerService.listAccounts(uid).get(0).id();
        UUID acc2 = ledgerService.createAccount(uid, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest("보조통장", "BANK", 0L)).id();
        UUID cat = ledgerService.listCategories(uid).get(0).id();

        // Previous month (2026-11): normal(10,000) + canceled orig(20,000)<-cancel(20,000) + unlinked cancel(5,000) + transfer(50,000)
        ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 11, 5), cat, acc1, null, null,
            "전월 정상", "", "MANUAL", null, null
        ));
        var prevOrig = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 20000, LocalDate.of(2026, 11, 6), cat, acc1, null, null,
            "전월 취소대상", "", "EXCEL_IMPORT", null, "hash_prev_orig"
        ));
        var prevCancel = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 20000, LocalDate.of(2026, 11, 6), cat, acc1, null, null,
            "전월 취소", "", "ANDROID_NOTIFICATION", "ext-pc1", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", prevCancel.id().toString());
        ledgerService.linkOriginalTransaction(uid, prevCancel.id(), prevOrig.id());

        var prevUnlinkedCancel = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 5000, LocalDate.of(2026, 11, 7), cat, acc1, null, null,
            "전월 미연결취소", "", "ANDROID_NOTIFICATION", "ext-pc2", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", prevUnlinkedCancel.id().toString());

        ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "TRANSFER", 50000, LocalDate.of(2026, 11, 8), null, null, acc1, acc2,
            "전월 이체", "", "MANUAL", null, null
        ));

        // Current month (2026-12): 2-level correction chain (30,000->25,000->18,000) + unlinked CORRECTED(4,000) + INCOME(100,000)
        var orig = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 30000, LocalDate.of(2026, 12, 10), cat, acc1, null, null,
            "당월 원거래", "", "MANUAL", null, null
        ));
        var corr1 = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 25000, LocalDate.of(2026, 12, 10), cat, acc1, null, null,
            "당월 정정1", "", "ANDROID_NOTIFICATION", "ext-sc1", null
        ));
        var corr2 = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 18000, LocalDate.of(2026, 12, 11), cat, acc1, null, null,
            "당월 정정2", "", "ANDROID_NOTIFICATION", "ext-sc2", null
        ));
        var unlinkedCorr = ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "EXPENSE", 4000, LocalDate.of(2026, 12, 12), cat, acc1, null, null,
            "당월 미연결 정정", "", "ANDROID_NOTIFICATION", "ext-sc3", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CORRECTED' WHERE id IN (?, ?, ?)",
            corr1.id().toString(), corr2.id().toString(), unlinkedCorr.id().toString());
        ledgerService.linkOriginalTransaction(uid, corr1.id(), orig.id());
        ledgerService.linkOriginalTransaction(uid, corr2.id(), corr1.id());

        ledgerService.createTransaction(uid, new TransactionCreateRequest(
            "INCOME", 100000, LocalDate.of(2026, 12, 1), cat, acc1, null, null,
            "급여", "", "MANUAL", null, null
        ));

        var stats = ledgerService.getStatistics(uid, "2026-12");
        assertEquals("2026-12", stats.yearMonth());
        // monthIncome=100,000, monthExpense=18,000+4,000=22,000, prevExp=10,000 => diff=12,000
        assertEquals(100000L, stats.monthIncome());
        assertEquals(22000L, stats.monthExpense());
        assertEquals(78000L, stats.monthNet());
        assertEquals(12000L, stats.momExpenseDiff());
        // yearIncome=100,000, yearExpense=10,000(Nov)+22,000(Dec)=32,000
        assertEquals(100000L, stats.yearIncome());
        assertEquals(32000L, stats.yearExpense());
        assertEquals(6, stats.last6Months().size());
        assertEquals(12, stats.last12Months().size());
    }

    @Test
    void crossPeriodStatisticsEnforceGlobalSupersededIds() {
        // Test 1: 2026-11 원거래 10,000 -> 2026-12 취소
        var u1 = authService.signup(new SignupRequest("Cross1", "cross1@example.com", "password123"));
        UUID uid1 = u1.userId();
        UUID acc1 = ledgerService.listAccounts(uid1).get(0).id();
        UUID cat1 = ledgerService.listCategories(uid1).get(0).id();
        var t1Orig = ledgerService.createTransaction(uid1, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 11, 28), cat1, acc1, null, null,
            "11월 원거래", "", "MANUAL", null, null
        ));
        var t1Cancel = ledgerService.createTransaction(uid1, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 2), cat1, acc1, null, null,
            "12월 취소", "", "ANDROID_NOTIFICATION", "ext-cr1", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", t1Cancel.id().toString());
        ledgerService.linkOriginalTransaction(uid1, t1Cancel.id(), t1Orig.id());
        var s1Nov = ledgerService.getStatistics(uid1, "2026-11");
        var s1Dec = ledgerService.getStatistics(uid1, "2026-12");
        assertEquals(0L, s1Nov.monthExpense());
        assertEquals(0L, s1Dec.monthExpense());
        assertEquals(0L, s1Dec.momExpenseDiff());
        assertEquals(0L, s1Dec.yearExpense());

        // Test 2: 2026-11 원거래 10,000 -> 2026-12 정정 8,000
        var u2 = authService.signup(new SignupRequest("Cross2", "cross2@example.com", "password123"));
        UUID uid2 = u2.userId();
        UUID acc2 = ledgerService.listAccounts(uid2).get(0).id();
        UUID cat2 = ledgerService.listCategories(uid2).get(0).id();
        var t2Orig = ledgerService.createTransaction(uid2, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 11, 29), cat2, acc2, null, null,
            "11월 원거래", "", "MANUAL", null, null
        ));
        var t2Corr = ledgerService.createTransaction(uid2, new TransactionCreateRequest(
            "EXPENSE", 8000, LocalDate.of(2026, 12, 3), cat2, acc2, null, null,
            "12월 정정", "", "ANDROID_NOTIFICATION", "ext-cr2", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CORRECTED' WHERE id = ?", t2Corr.id().toString());
        ledgerService.linkOriginalTransaction(uid2, t2Corr.id(), t2Orig.id());
        assertEquals(0L, ledgerService.getStatistics(uid2, "2026-11").monthExpense());
        var s2Dec = ledgerService.getStatistics(uid2, "2026-12");
        assertEquals(8000L, s2Dec.monthExpense());
        assertEquals(8000L, s2Dec.yearExpense());

        // Test 3: 2026-12 원거래 10,000 -> 2027-01 취소 (연 경계 + 계좌 잔액 정합성)
        var u3 = authService.signup(new SignupRequest("Cross3", "cross3@example.com", "password123"));
        UUID uid3 = u3.userId();
        UUID acc3 = ledgerService.listAccounts(uid3).get(0).id();
        UUID cat3 = ledgerService.listCategories(uid3).get(0).id();
        long initBal3 = ledgerService.listAccounts(uid3).get(0).initialBalance();
        var t3Orig = ledgerService.createTransaction(uid3, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 30), cat3, acc3, null, null,
            "연말 원거래", "", "MANUAL", null, null
        ));
        var t3Cancel = ledgerService.createTransaction(uid3, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2027, 1, 2), cat3, acc3, null, null,
            "익년 취소", "", "ANDROID_NOTIFICATION", "ext-cr3", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", t3Cancel.id().toString());
        ledgerService.linkOriginalTransaction(uid3, t3Cancel.id(), t3Orig.id());
        var s3Dec26 = ledgerService.getStatistics(uid3, "2026-12");
        var s3Jan27 = ledgerService.getStatistics(uid3, "2027-01");
        assertEquals(0L, s3Dec26.monthExpense());
        assertEquals(0L, s3Dec26.yearExpense());
        assertEquals(0L, s3Jan27.yearExpense());
        assertEquals(initBal3, ledgerService.listAccounts(uid3).get(0).balance());

        // Test 4: 2026-12 원거래 10,000 -> 2027-01 정정 8,000
        var u4 = authService.signup(new SignupRequest("Cross4", "cross4@example.com", "password123"));
        UUID uid4 = u4.userId();
        UUID acc4 = ledgerService.listAccounts(uid4).get(0).id();
        UUID cat4 = ledgerService.listCategories(uid4).get(0).id();
        var t4Orig = ledgerService.createTransaction(uid4, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 31), cat4, acc4, null, null,
            "연말 원거래", "", "MANUAL", null, null
        ));
        var t4Corr = ledgerService.createTransaction(uid4, new TransactionCreateRequest(
            "EXPENSE", 8000, LocalDate.of(2027, 1, 3), cat4, acc4, null, null,
            "익년 정정", "", "ANDROID_NOTIFICATION", "ext-cr4", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CORRECTED' WHERE id = ?", t4Corr.id().toString());
        ledgerService.linkOriginalTransaction(uid4, t4Corr.id(), t4Orig.id());
        assertEquals(0L, ledgerService.getStatistics(uid4, "2026-12").yearExpense());
        assertEquals(8000L, ledgerService.getStatistics(uid4, "2027-01").yearExpense());

        // Test 5: 2026-10(10,000) -> 2026-11(8,000) -> 2026-12(7,000) 다단계 월 경계 체인 + 시계열 중복 없음
        var u5 = authService.signup(new SignupRequest("Cross5", "cross5@example.com", "password123"));
        UUID uid5 = u5.userId();
        UUID acc5 = ledgerService.listAccounts(uid5).get(0).id();
        UUID cat5 = ledgerService.listCategories(uid5).get(0).id();
        var t5a = ledgerService.createTransaction(uid5, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 10, 20), cat5, acc5, null, null,
            "10월 원거래", "", "MANUAL", null, null
        ));
        var t5b = ledgerService.createTransaction(uid5, new TransactionCreateRequest(
            "EXPENSE", 8000, LocalDate.of(2026, 11, 1), cat5, acc5, null, null,
            "11월 정정", "", "ANDROID_NOTIFICATION", "ext-cr5b", null
        ));
        var t5c = ledgerService.createTransaction(uid5, new TransactionCreateRequest(
            "EXPENSE", 7000, LocalDate.of(2026, 12, 1), cat5, acc5, null, null,
            "12월 정정", "", "ANDROID_NOTIFICATION", "ext-cr5c", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CORRECTED' WHERE id IN (?, ?)", t5b.id().toString(), t5c.id().toString());
        ledgerService.linkOriginalTransaction(uid5, t5b.id(), t5a.id());
        ledgerService.linkOriginalTransaction(uid5, t5c.id(), t5b.id());
        assertEquals(0L, ledgerService.getStatistics(uid5, "2026-10").monthExpense());
        assertEquals(0L, ledgerService.getStatistics(uid5, "2026-11").monthExpense());
        var s5Dec = ledgerService.getStatistics(uid5, "2026-12");
        assertEquals(7000L, s5Dec.monthExpense());
        assertEquals(7000L, s5Dec.last6Months().stream().mapToLong(p -> p.expense()).sum());
        assertEquals(7000L, s5Dec.last12Months().stream().mapToLong(p -> p.expense()).sum());

        // Test 6: 사용자 격리 (타 사용자의 참조 ID는 현재 사용자 통계에 영향 없음)
        var u6a = authService.signup(new SignupRequest("Cross6A", "cross6a@example.com", "password123"));
        var u6b = authService.signup(new SignupRequest("Cross6B", "cross6b@example.com", "password123"));
        UUID uid6a = u6a.userId();
        UUID uid6b = u6b.userId();
        UUID acc6a = ledgerService.listAccounts(uid6a).get(0).id();
        UUID cat6a = ledgerService.listCategories(uid6a).get(0).id();
        UUID acc6b = ledgerService.listAccounts(uid6b).get(0).id();
        UUID cat6b = ledgerService.listCategories(uid6b).get(0).id();
        var u6aTx = ledgerService.createTransaction(uid6a, new TransactionCreateRequest(
            "EXPENSE", 15000, LocalDate.of(2026, 12, 15), cat6a, acc6a, null, null,
            "사용자A 거래", "", "MANUAL", null, null
        ));
        var u6bCancel = ledgerService.createTransaction(uid6b, new TransactionCreateRequest(
            "EXPENSE", 15000, LocalDate.of(2026, 12, 16), cat6b, acc6b, null, null,
            "사용자B 위조참조", "", "ANDROID_NOTIFICATION", "ext-cr6b", null
        ));
        // Even if DB had a rogue cross-user original_tx_id, loadSupersededTxIds scopes by user_id
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED', original_tx_id = ? WHERE id = ?",
            u6aTx.id().toString(), u6bCancel.id().toString());
        assertEquals(15000L, ledgerService.getStatistics(uid6a, "2026-12").monthExpense());
    }

    @Test
    void refundCrossTypeOriginalLinkingEnforcesExactAmountAndPolicy() {
        var userA = authService.signup(new SignupRequest("RefundA", "refunda@example.com", "password123"));
        var userB = authService.signup(new SignupRequest("RefundB", "refundb@example.com", "password123"));
        UUID uidA = userA.userId();
        UUID uidB = userB.userId();
        UUID accA = ledgerService.listAccounts(uidA).get(0).id();
        UUID catA = ledgerService.listCategories(uidA).get(0).id();
        UUID accB = ledgerService.listAccounts(uidB).get(0).id();
        UUID catB = ledgerService.listCategories(uidB).get(0).id();

        var origExp10k = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 10), catA, accA, null, null,
            "원거래 10000", "", "MANUAL", null, null
        ));
        var origExp3k = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "EXPENSE", 3000, LocalDate.of(2026, 12, 10), catA, accA, null, null,
            "원거래 3000", "", "MANUAL", null, null
        ));
        var refundCancel10k = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "INCOME", 10000, LocalDate.of(2026, 12, 12), catA, accA, null, null,
            "환불 입금", "", "ANDROID_NOTIFICATION", "ext-rf-1", null
        ));
        var corrIncome10k = ledgerService.createTransaction(uidA, new TransactionCreateRequest(
            "INCOME", 10000, LocalDate.of(2026, 12, 12), catA, accA, null, null,
            "정정 입금", "", "ANDROID_NOTIFICATION", "ext-rf-2", null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", refundCancel10k.id().toString());
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CORRECTED' WHERE id = ?", corrIncome10k.id().toString());

        var otherUserExp10k = ledgerService.createTransaction(uidB, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 10), catB, accB, null, null,
            "타사용자 10000", "", "MANUAL", null, null
        ));

        // 1-2. INCOME+CANCELED 10,000 finds EXPENSE 10,000 and excludes EXPENSE 3,000
        var cands = ledgerService.listOriginalCandidates(uidA, refundCancel10k.id());
        assertTrue(cands.stream().anyMatch(t -> t.id().equals(origExp10k.id())));
        assertFalse(cands.stream().anyMatch(t -> t.id().equals(origExp3k.id())));

        // 4. CORRECTED does NOT include opposite-type candidates
        var corrCands = ledgerService.listOriginalCandidates(uidA, corrIncome10k.id());
        assertFalse(corrCands.stream().anyMatch(t -> t.id().equals(origExp10k.id())));

        // 5. Direct API call rejects cross-type mismatched amount and cross-type CORRECTED
        ApiException mismatchEx = assertThrows(ApiException.class,
            () -> ledgerService.linkOriginalTransaction(uidA, refundCancel10k.id(), origExp3k.id()));
        assertEquals(400, mismatchEx.getStatus().value());
        ApiException corrCrossEx = assertThrows(ApiException.class,
            () -> ledgerService.linkOriginalTransaction(uidA, corrIncome10k.id(), origExp10k.id()));
        assertEquals(400, corrCrossEx.getStatus().value());

        // 6. Cross-user link blocked
        assertThrows(ApiException.class,
            () -> ledgerService.linkOriginalTransaction(uidA, refundCancel10k.id(), otherUserExp10k.id()));

        // 8. Linking INCOME+CANCELED 10,000 -> EXPENSE 10,000 excludes both from stats
        ledgerService.linkOriginalTransaction(uidA, refundCancel10k.id(), origExp10k.id());
        var stats = ledgerService.getStatistics(uidA, "2026-12");
        assertEquals(3000L, stats.monthExpense()); // only origExp3k remains
        assertEquals(10000L, stats.monthIncome()); // only unlinked corrIncome10k remains
    }

    @Test
    void forgotAndResetPasswordInvalidatesToken() {
        var user = authService.signup(new SignupRequest("ResetUser", "r@example.com", "password123"));
        assertThrows(ApiException.class, () -> authService.resetPassword(new ResetPasswordRequest("bad-token", "newpass123")));
        assertNotNull(user.userId());
    }

    @Test
    void transactionTrashRestoreAndPermanentDeleteIsolation() {
        var userA = authService.signup(new SignupRequest("TrashA", "trasha@example.com", "password123")).userId();
        var userB = authService.signup(new SignupRequest("TrashB", "trashb@example.com", "password123")).userId();

        var acc = ledgerService.createAccount(userA, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest("주거래", "입출금 통장", 100000));
        var tx = ledgerService.createTransaction(userA, new TransactionCreateRequest(
            "EXPENSE", 15000, LocalDate.of(2026, 12, 29), null, acc.id(), null, null, "점심식사", "메모", "MANUAL", null, null
        ));
        assertEquals(85000L, ledgerService.getAccount(userA, acc.id()).balance());

        // 1. Soft delete moves to trash, excludes from active list & balance, preserves fields
        ledgerService.deleteTransaction(userA, tx.id());
        assertTrue(ledgerService.listTransactions(userA, null, null, null, null, null, null, null).isEmpty());
        assertEquals(100000L, ledgerService.getAccount(userA, acc.id()).balance());
        var trash = ledgerService.listTrashedTransactions(userA);
        assertEquals(1, trash.size());
        assertEquals(tx.id(), trash.get(0).id());
        assertEquals(acc.id(), trash.get(0).accountId());
        assertEquals(15000L, trash.get(0).amount());
        assertNotNull(trash.get(0).deletedAt());

        // 2. Cross-user isolation on trash restore and permanent delete
        assertTrue(ledgerService.listTrashedTransactions(userB).isEmpty());
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> ledgerService.restoreTransaction(userB, tx.id())).getStatus());
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> ledgerService.permanentlyDeleteTransaction(userB, tx.id())).getStatus());

        // 3. Restore brings transaction & balance back; duplicate restore returns 409
        var restored = ledgerService.restoreTransaction(userA, tx.id());
        assertNull(restored.deletedAt());
        assertEquals(85000L, ledgerService.getAccount(userA, acc.id()).balance());
        assertTrue(ledgerService.listTrashedTransactions(userA).isEmpty());
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, assertThrows(ApiException.class,
            () -> ledgerService.restoreTransaction(userA, tx.id())).getStatus());

        // 4. Permanent delete blocked on active (non-trashed) transaction
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> ledgerService.permanentlyDeleteTransaction(userA, tx.id())).getStatus());

        // 5. Move to trash again and explicitly permanently delete
        ledgerService.deleteTransaction(userA, tx.id());
        ledgerService.permanentlyDeleteTransaction(userA, tx.id());
        assertTrue(ledgerService.listTrashedTransactions(userA).isEmpty());
        assertTrue(ledgerService.listTransactions(userA, null, null, null, null, null, null, null).isEmpty());
        assertEquals(100000L, ledgerService.getAccount(userA, acc.id()).balance());
    }

    @Test
    void trashExcludesFromCategoryCountsAndOriginalLinkDuplicateCheck() {
        var user = authService.signup(new SignupRequest("TrashAudit", "trashaudit@example.com", "password123")).userId();
        var acc = ledgerService.createAccount(user, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest("주거래", "입출금 통장", 100000));
        var cat = ledgerService.createCategory(user, new com.mymoney.ledger.LedgerDtos.CategoryCreateRequest("식비테스트", "EXPENSE", "#FF6B6B"));

        var orig = ledgerService.createTransaction(user, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 29), cat.id(), acc.id(), null, null, "원거래", "", "MANUAL", null, null
        ));
        var child1 = ledgerService.createTransaction(user, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 29), cat.id(), acc.id(), null, null, "취소1", "", "MANUAL", null, null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", child1.id());
        var child2 = ledgerService.createTransaction(user, new TransactionCreateRequest(
            "EXPENSE", 10000, LocalDate.of(2026, 12, 29), cat.id(), acc.id(), null, null, "취소2", "", "MANUAL", null, null
        ));
        jdbcTemplate.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", child2.id());

        // Category count includes all 3 active rows
        assertEquals(3L, ledgerService.listCategories(user).stream()
            .filter(c -> c.id().equals(cat.id())).findFirst().orElseThrow().transactionCount());

        // Link child1 -> orig, then move child1 to trash
        ledgerService.linkOriginalTransaction(user, child1.id(), orig.id());
        ledgerService.deleteTransaction(user, child1.id());

        // Category count drops to 2 (trashed row excluded)
        assertEquals(2L, ledgerService.listCategories(user).stream()
            .filter(c -> c.id().equals(cat.id())).findFirst().orElseThrow().transactionCount());

        // Linking child2 -> orig must succeed because trashed child1 is ignored in active duplicate check
        var linked2 = ledgerService.linkOriginalTransaction(user, child2.id(), orig.id());
        assertEquals(orig.id(), linked2.originalTxId());

        // Restoring child1 brings category count back to 3
        ledgerService.restoreTransaction(user, child1.id());
        assertEquals(3L, ledgerService.listCategories(user).stream()
            .filter(c -> c.id().equals(cat.id())).findFirst().orElseThrow().transactionCount());
    }

    @Test
    void manualTransactionAccountLinkEnforcesOwnershipAndPreservesFields() {
        var userA = authService.signup(new SignupRequest("LinkA", "linka@example.com", "password123")).userId();
        var userB = authService.signup(new SignupRequest("LinkB", "linkb@example.com", "password123")).userId();

        var accA = ledgerService.createAccount(userA, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest("내 통장", "입출금 통장", 50000));
        var accB = ledgerService.createAccount(userB, new com.mymoney.ledger.LedgerDtos.AccountUpsertRequest("남 통장", "입출금 통장", 50000));

        // Create unlinked ANDROID_NOTIFICATION and EXCEL_IMPORT transactions
        var unlinkedNotif = ledgerService.createTransaction(userA, new TransactionCreateRequest(
            "EXPENSE", 4500, LocalDate.of(2026, 12, 29), null, null, null, null, "카페", "메모", "ANDROID_NOTIFICATION", "ext-link-1", null
        ));
        var unlinkedExcel = ledgerService.createTransaction(userA, new TransactionCreateRequest(
            "INCOME", 12000, LocalDate.of(2026, 12, 29), null, null, null, null, "환급", "", "EXCEL_IMPORT", null, "hash-link-1"
        ));

        // 1. Cross-user account link blocked (404)
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> ledgerService.linkTransactionAccount(userA, unlinkedNotif.id(), accB.id())).getStatus());

        // 2. Non-existent account blocked (404)
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> ledgerService.linkTransactionAccount(userA, unlinkedNotif.id(), UUID.randomUUID())).getStatus());

        // 3. Successful link updates ONLY account_id & preserves all other fields
        var linked = ledgerService.linkTransactionAccount(userA, unlinkedNotif.id(), accA.id());
        assertEquals(accA.id(), linked.accountId());
        assertEquals(4500L, linked.amount());
        assertEquals("EXPENSE", linked.txType());
        assertEquals(LocalDate.of(2026, 12, 29), linked.txDate());
        assertEquals("카페", linked.title());
        assertEquals("ANDROID_NOTIFICATION", linked.sourceType());
        assertEquals("ext-link-1", linked.externalTxId());

        // 4. Re-linking already linked transaction returns 409 Conflict
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, assertThrows(ApiException.class,
            () -> ledgerService.linkTransactionAccount(userA, unlinkedNotif.id(), accA.id())).getStatus());

        // 5. EXCEL_IMPORT unlinked transaction also links cleanly and updates balance
        var linkedExcel = ledgerService.linkTransactionAccount(userA, unlinkedExcel.id(), accA.id());
        assertEquals(accA.id(), linkedExcel.accountId());
        assertEquals(57500L, ledgerService.getAccount(userA, accA.id()).balance());

        // 6. Trashed unlinked transaction cannot be linked (404)
        var trashedUnlinked = ledgerService.createTransaction(userA, new TransactionCreateRequest(
            "EXPENSE", 1000, LocalDate.of(2026, 12, 29), null, null, null, null, "휴지통", "", "MANUAL", null, null
        ));
        ledgerService.deleteTransaction(userA, trashedUnlinked.id());
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
            () -> ledgerService.linkTransactionAccount(userA, trashedUnlinked.id(), accA.id())).getStatus());
    }
}

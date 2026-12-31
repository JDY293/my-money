package com.mymoney.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.common.ApiException;
import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerService;
import com.mymoney.policy.PolicyDtos.ConsentSubmissionDto;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:mymoney_policy;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "app.email.provider-configured=false",
    "app.retention.enabled=false",
    "app.bank.mock-enabled=true"
})
class PolicyAndRetentionTest {

    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired AuthService authService;
    @Autowired PolicyService policyService;
    @Autowired ConsentEnforcementInterceptor interceptor;
    @Autowired RetentionCleanupService cleanupService;
    @Autowired LedgerService ledgerService;

    @BeforeEach
    void initSchema() {
        SecurityContextHolder.clearContext();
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

    private List<ConsentSubmissionDto> validConsents() {
        return List.of(
            new ConsentSubmissionDto(PolicyService.CODE_TERMS, "1.0", "AGREED"),
            new ConsentSubmissionDto(PolicyService.CODE_PRIVACY, "1.0", "AGREED")
        );
    }

    @Test
    void signupRejectsMissingOrInvalidVersionConsents() {
        // Missing consents
        ApiException missing = assertThrows(
            ApiException.class,
            () -> authService.signupWithConsents(new SignupRequest("U1", "u1@example.com", "password123"), "10.0.0.1")
        );
        assertEquals("CONSENT_REQUIRED", missing.getCode());

        // Only one consent provided
        ApiException partial = assertThrows(
            ApiException.class,
            () -> authService.signupWithConsents(new SignupRequest(
                "U1", "u1@example.com", "password123",
                List.of(new ConsentSubmissionDto(PolicyService.CODE_TERMS, "1.0", "AGREED"))
            ), "10.0.0.1")
        );
        assertEquals("CONSENT_REQUIRED", partial.getCode());

        // Past/future policy version
        ApiException wrongVer = assertThrows(
            ApiException.class,
            () -> authService.signupWithConsents(new SignupRequest(
                "U1", "u1@example.com", "password123",
                List.of(
                    new ConsentSubmissionDto(PolicyService.CODE_TERMS, "0.9", "AGREED"),
                    new ConsentSubmissionDto(PolicyService.CODE_PRIVACY, "2.0", "AGREED")
                )
            ), "10.0.0.1")
        );
        assertEquals("INVALID_POLICY_VERSION", wrongVer.getCode());

        // Valid signup stores both consent events
        var created = authService.signupWithConsents(
            new SignupRequest("Valid", "valid@example.com", "password123", validConsents()),
            "10.0.0.1"
        );
        var consentResp = policyService.getUserConsents(created.userId());
        assertFalse(consentResp.requiresReconsent());
        assertEquals(2, consentResp.history().size());
        assertTrue(consentResp.history().stream().allMatch(e -> "SIGNUP".equals(e.source())));
    }

    @Test
    void existingUserRequiresReconsentAndFinancialApiIsBlockedUntilConsented() {
        var existing = authService.signup(new SignupRequest("Existing", "existing@example.com", "password123"), "10.0.0.1");
        UUID userId = existing.userId();

        // No backfill: user has no consent rows
        assertTrue(policyService.getUserConsents(userId).requiresReconsent());

        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(new AuthenticatedUser(userId, "existing@example.com", "USER"), null, List.of())
        );

        // Policy / consent endpoints remain accessible
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/api/users/me/consents"), new MockHttpServletResponse(), new Object()));
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/api/policies/current"), new MockHttpServletResponse(), new Object()));

        // Financial APIs blocked with 403 CONSENT_REQUIRED
        ApiException blocked = assertThrows(
            ApiException.class,
            () -> interceptor.preHandle(new MockHttpServletRequest("GET", "/api/transactions"), new MockHttpServletResponse(), new Object())
        );
        assertEquals(HttpStatus.FORBIDDEN, blocked.getStatus());
        assertEquals("CONSENT_REQUIRED", blocked.getCode());

        // Re-consent completes -> financial API allowed
        policyService.recordConsents(userId, "RECONSENT", validConsents());
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/api/transactions"), new MockHttpServletResponse(), new Object()));

        // Duplicate submission is idempotent (no duplicate rows)
        policyService.recordConsents(userId, "SETTINGS", validConsents());
        assertEquals(2, policyService.getUserConsents(userId).history().size());

        // Withdrawal on required policy is rejected
        ApiException withdrawEx = assertThrows(
            ApiException.class,
            () -> policyService.recordConsents(userId, "SETTINGS", List.of(
                new ConsentSubmissionDto(PolicyService.CODE_TERMS, "1.0", "WITHDRAWN")
            ))
        );
        assertEquals("WITHDRAWAL_REQUIRES_ACCOUNT_DELETE", withdrawEx.getCode());
    }

    @Test
    void consentDataIsIsolatedBetweenUsers() {
        var uA = authService.signupWithConsents(new SignupRequest("A", "a@example.com", "password123", validConsents()), "10.0.0.1");
        var uB = authService.signup(new SignupRequest("B", "b@example.com", "password123"), "10.0.0.2");

        assertFalse(policyService.getUserConsents(uA.userId()).requiresReconsent());
        assertTrue(policyService.getUserConsents(uB.userId()).requiresReconsent());
        assertEquals(0, policyService.getUserConsents(uB.userId()).history().size());
    }

    @Test
    void emailSendLogsPurgeOnlyAfter90DaysIncludingNullUserIdAndIsIdempotent() {
        Instant now = Instant.now();
        UUID keepId = UUID.randomUUID();
        UUID oldUserLogId = UUID.randomUUID();
        UUID oldNullLogId = UUID.randomUUID();

        var u = authService.signup(new SignupRequest("LogUser", "log@example.com", "password123"), "10.0.0.1");
        jdbcTemplate.update("DELETE FROM email_verification_send_logs");

        jdbcTemplate.update(
            "INSERT INTO email_verification_send_logs (id, user_id, email, client_ip, send_type, status, created_at) VALUES (?, ?, ?, ?, 'EMAIL_VERIFY', 'SENT', ?)",
            keepId, u.userId(), "log@example.com", "10.0.0.1", Timestamp.from(now.minus(Duration.ofDays(89)))
        );
        jdbcTemplate.update(
            "INSERT INTO email_verification_send_logs (id, user_id, email, client_ip, send_type, status, created_at) VALUES (?, ?, ?, ?, 'EMAIL_VERIFY', 'SENT', ?)",
            oldUserLogId, u.userId(), "log@example.com", "10.0.0.1", Timestamp.from(now.minus(Duration.ofDays(91)))
        );
        jdbcTemplate.update(
            "INSERT INTO email_verification_send_logs (id, user_id, email, client_ip, send_type, status, created_at) VALUES (?, NULL, ?, ?, 'EMAIL_VERIFY', 'NOT_CONFIGURED', ?)",
            oldNullLogId, "unknown@example.com", "10.0.0.2", Timestamp.from(now.minus(Duration.ofDays(100)))
        );

        int deletedFirst = cleanupService.purgeOldEmailSendLogs(now, 1);
        assertEquals(2, deletedFirst);
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_verification_send_logs", Integer.class));
        assertEquals(keepId, jdbcTemplate.queryForObject("SELECT id FROM email_verification_send_logs", UUID.class));

        // Idempotent re-run
        assertEquals(0, cleanupService.purgeOldEmailSendLogs(now, 1));
    }

    @Test
    void trashTransactionsPurgeOnlyAfter30DaysAndPreserveActiveRows() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var u = authService.signup(new SignupRequest("TxUser", "tx@example.com", "password123"), "10.0.0.1");
        UUID activeId = UUID.randomUUID();
        UUID recentTrashId = UUID.randomUUID();
        UUID expiredTrashId = UUID.randomUUID();

        insertTx(activeId, u.userId(), null);
        insertTx(recentTrashId, u.userId(), now.minus(Duration.ofDays(29)));
        insertTx(expiredTrashId, u.userId(), now.minus(Duration.ofDays(30)));

        int deleted = cleanupService.purgeExpiredTrashTransactions(now, 1);
        assertEquals(1, deleted);

        // Active & 29-day trash preserved; 30-day trash permanently deleted
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, activeId));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, recentTrashId));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, expiredTrashId));

        // Cannot restore permanently deleted transaction
        assertThrows(ApiException.class, () -> ledgerService.restoreTransaction(u.userId(), expiredTrashId));

        // Idempotent re-run
        assertEquals(0, cleanupService.purgeExpiredTrashTransactions(now, 1));
    }

    @Test
    void concurrentDuplicateConsentRequestsCreateSingleAgreedEventPerPolicy() throws Exception {
        var uA = authService.signup(new SignupRequest("ConcA", "conca@example.com", "password123"), "10.0.0.1");
        var uB = authService.signup(new SignupRequest("ConcB", "concb@example.com", "password123"), "10.0.0.2");

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try {
            var f1 = pool.submit(() -> { start.await(); policyService.recordConsents(uA.userId(), "RECONSENT", validConsents()); return null; });
            var f2 = pool.submit(() -> { start.await(); policyService.recordConsents(uA.userId(), "RECONSENT", validConsents()); return null; });
            var f3 = pool.submit(() -> { start.await(); policyService.recordConsents(uB.userId(), "RECONSENT", validConsents()); return null; });
            var f4 = pool.submit(() -> { start.await(); policyService.recordConsents(uB.userId(), "RECONSENT", validConsents()); return null; });
            start.countDown();
            f1.get(); f2.get(); f3.get(); f4.get();
        } finally {
            pool.shutdown();
        }

        assertEquals(2, policyService.getUserConsents(uA.userId()).history().size());
        assertEquals(2, policyService.getUserConsents(uB.userId()).history().size());
    }

    @Test
    void reconsentAfterHistoricalWithdrawnEventAppendsNewAgreedRow() {
        var u = authService.signup(new SignupRequest("ReAgree", "reagree@example.com", "password123"), "10.0.0.1");
        Instant past = Instant.now().minus(Duration.ofHours(1));
        jdbcTemplate.update(
            """
            INSERT INTO user_consents (id, user_id, consent_code, policy_version, action, source, occurred_at, created_at)
            VALUES (?, ?, ?, '1.0', 'WITHDRAWN', 'SETTINGS', ?, ?)
            """,
            UUID.randomUUID(), u.userId(), PolicyService.CODE_TERMS, Timestamp.from(past), Timestamp.from(past)
        );
        assertTrue(policyService.getUserConsents(u.userId()).requiresReconsent());

        policyService.recordConsents(u.userId(), "RECONSENT", validConsents());
        var resp = policyService.getUserConsents(u.userId());
        assertFalse(resp.requiresReconsent());
        // Historical WITHDRAWN preserved + 2 new AGREED rows appended = 3
        assertEquals(3, resp.history().size());
    }

    @Test
    void notificationIngestExceptionDoesNotUnlockFinancialApis() {
        var u = authService.signup(new SignupRequest("DevUser", "devuser@example.com", "password123"), "10.0.0.1");
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(new AuthenticatedUser(u.userId(), "devuser@example.com", "USER"), null, List.of())
        );

        assertTrue(interceptor.preHandle(
            new MockHttpServletRequest("POST", "/api/notification-ingest/transactions"),
            new MockHttpServletResponse(),
            new Object()
        ));

        ApiException blocked = assertThrows(
            ApiException.class,
            () -> interceptor.preHandle(
                new MockHttpServletRequest("GET", "/api/transactions"),
                new MockHttpServletResponse(),
                new Object()
            )
        );
        assertEquals("CONSENT_REQUIRED", blocked.getCode());
    }

    @Test
    void manualPermanentDeleteDetachesOriginalTxReferencesAndProtectsActiveRows() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var u = authService.signup(new SignupRequest("RefUser", "ref@example.com", "password123"), "10.0.0.1");
        UUID origTrashId = UUID.randomUUID();
        UUID childId = UUID.randomUUID();
        UUID activeOrigId = UUID.randomUUID();
        UUID activeChildId = UUID.randomUUID();

        insertTx(origTrashId, u.userId(), now.minus(Duration.ofDays(1)));
        insertTx(childId, u.userId(), null);
        jdbcTemplate.update("UPDATE transactions SET original_tx_id = ? WHERE id = ?", origTrashId, childId);

        insertTx(activeOrigId, u.userId(), null);
        insertTx(activeChildId, u.userId(), null);
        jdbcTemplate.update("UPDATE transactions SET original_tx_id = ? WHERE id = ?", activeOrigId, activeChildId);

        // Active transaction cannot be permanently deleted and keeps its reference intact
        assertThrows(ApiException.class, () -> ledgerService.permanentlyDeleteTransaction(u.userId(), activeOrigId));
        assertEquals(activeOrigId, jdbcTemplate.queryForObject("SELECT original_tx_id FROM transactions WHERE id = ?", UUID.class, activeChildId));

        // Soft-deleted transaction can be permanently deleted and detaches child original_tx_id
        ledgerService.permanentlyDeleteTransaction(u.userId(), origTrashId);
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, origTrashId));
        assertNull(jdbcTemplate.queryForObject("SELECT original_tx_id FROM transactions WHERE id = ?", UUID.class, childId));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, childId));
    }

    @Test
    void autoPurgeDetachesOriginalTxReferencesOnExpiredTrashRows() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var u = authService.signup(new SignupRequest("PurgeRef", "purgeref@example.com", "password123"), "10.0.0.1");
        UUID expiredOrigId = UUID.randomUUID();
        UUID activeChildId = UUID.randomUUID();

        insertTx(expiredOrigId, u.userId(), now.minus(Duration.ofDays(31)));
        insertTx(activeChildId, u.userId(), null);
        jdbcTemplate.update("UPDATE transactions SET original_tx_id = ? WHERE id = ?", expiredOrigId, activeChildId);

        assertEquals(1, cleanupService.purgeExpiredTrashTransactions(now, 10));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, expiredOrigId));
        assertNull(jdbcTemplate.queryForObject("SELECT original_tx_id FROM transactions WHERE id = ?", UUID.class, activeChildId));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM transactions WHERE id = ?", Integer.class, activeChildId));
    }

    @Test
    void verificationTokensPurgeOnlyAfter30DaysPastExpiryAndBatchIdempotently() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var u = authService.signup(new SignupRequest("VtUser", "vt@example.com", "password123"), "10.0.0.1");
        jdbcTemplate.update("DELETE FROM verification_tokens");

        UUID activeId = UUID.randomUUID();
        UUID exp29Id = UUID.randomUUID();
        UUID exp30Id = UUID.randomUUID();
        UUID exp31Id = UUID.randomUUID();

        insertVerificationToken(activeId, u.userId(), "EMAIL_VERIFY", now.plus(Duration.ofDays(1)), null);
        insertVerificationToken(exp29Id, u.userId(), "EMAIL_VERIFY", now.minus(Duration.ofDays(29)), null);
        insertVerificationToken(exp30Id, u.userId(), "EMAIL_VERIFY", now.minus(Duration.ofDays(30)), now.minus(Duration.ofDays(30)));
        insertVerificationToken(exp31Id, u.userId(), "PASSWORD_RESET", now.minus(Duration.ofDays(31)), null);
        for (int i = 0; i < 503; i++) {
            insertVerificationToken(UUID.randomUUID(), u.userId(), "EMAIL_VERIFY", now.minus(Duration.ofDays(40)), null);
        }

        int deleted = cleanupService.purgeExpiredVerificationTokens(now, 500);
        assertEquals(505, deleted);
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, activeId));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, exp29Id));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, exp30Id));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM verification_tokens WHERE id = ?", Integer.class, exp31Id));
        assertEquals(0, cleanupService.purgeExpiredVerificationTokens(now, 500));
    }

    @Test
    void refreshTokensPurgeRespectingLaterOfExpiresAndRevokedTimestamps() {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var u = authService.signup(new SignupRequest("RtUser", "rt@example.com", "password123"), "10.0.0.1");
        UUID fam = UUID.randomUUID();

        UUID activeId = UUID.randomUUID();
        UUID exp29Id = UUID.randomUUID();
        UUID rev29Exp40Id = UUID.randomUUID();
        UUID rev40Exp29Id = UUID.randomUUID();
        UUID exp30UnrevokedId = UUID.randomUUID();
        UUID rev30Exp31Id = UUID.randomUUID();
        UUID childKeepId = UUID.randomUUID();

        insertRefreshToken(activeId, u.userId(), fam, now.plus(Duration.ofDays(10)), null, null);
        insertRefreshToken(exp29Id, u.userId(), fam, now.minus(Duration.ofDays(29)), null, null);
        // revoked 29d ago, expired 40d ago -> later is 29d ago -> MUST BE KEPT!
        insertRefreshToken(rev29Exp40Id, u.userId(), fam, now.minus(Duration.ofDays(40)), now.minus(Duration.ofDays(29)), null);
        // revoked 40d ago, expired 29d ago -> later is 29d ago -> MUST BE KEPT!
        insertRefreshToken(rev40Exp29Id, u.userId(), fam, now.minus(Duration.ofDays(29)), now.minus(Duration.ofDays(40)), null);
        // expired 30d ago, unrevoked -> DELETED
        insertRefreshToken(exp30UnrevokedId, u.userId(), fam, now.minus(Duration.ofDays(30)), null, childKeepId);
        // revoked 30d ago, expired 31d ago -> later is 30d ago -> DELETED
        insertRefreshToken(rev30Exp31Id, u.userId(), fam, now.minus(Duration.ofDays(31)), now.minus(Duration.ofDays(30)), null);
        insertRefreshToken(childKeepId, u.userId(), fam, now.plus(Duration.ofDays(7)), null, null);
        for (int i = 0; i < 503; i++) {
            insertRefreshToken(UUID.randomUUID(), u.userId(), fam, now.minus(Duration.ofDays(45)), now.minus(Duration.ofDays(45)), null);
        }

        int deleted = cleanupService.purgeExpiredRefreshTokens(now, 500);
        assertEquals(505, deleted);
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, activeId));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, exp29Id));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rev29Exp40Id));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rev40Exp29Id));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, childKeepId));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, exp30UnrevokedId));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, rev30Exp31Id));
        assertEquals(0, cleanupService.purgeExpiredRefreshTokens(now, 500));
    }

    private void insertVerificationToken(UUID id, UUID userId, String type, Instant expiresAt, Instant usedAt) {
        jdbcTemplate.update(
            "INSERT INTO verification_tokens (id, user_id, token_type, token_hash, expires_at, used_at) VALUES (?, ?, ?, ?, ?, ?)",
            id, userId, type, "h_" + id.toString().replace("-", ""), Timestamp.from(expiresAt), usedAt == null ? null : Timestamp.from(usedAt)
        );
    }

    private void insertRefreshToken(UUID id, UUID userId, UUID familyId, Instant expiresAt, Instant revokedAt, UUID replacedBy) {
        jdbcTemplate.update(
            "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, device_label, expires_at, revoked_at, replaced_by) VALUES (?, ?, ?, ?, 'Web', ?, ?, ?)",
            id, userId, "rt_" + id.toString().replace("-", ""), familyId,
            Timestamp.from(expiresAt), revokedAt == null ? null : Timestamp.from(revokedAt), replacedBy
        );
    }

    private void insertTx(UUID id, UUID userId, Instant deletedAt) {
        jdbcTemplate.update(
            """
            INSERT INTO transactions (id, user_id, tx_type, amount, tx_date, title, memo, source_type, deleted_at)
            VALUES (?, ?, 'EXPENSE', 1000, ?, 'test', '', 'MANUAL', ?)
            """,
            id, userId, java.sql.Date.valueOf(LocalDate.now()), deletedAt == null ? null : Timestamp.from(deletedAt)
        );
    }
}

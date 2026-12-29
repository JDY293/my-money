package com.mymoney.bank;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.AppProperties;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:mymoney_refresh;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "app.bank.mock-enabled=true",
    "app.email.provider-configured=false"
})
class OAuthTokenRefreshTest {

    @Autowired AuthService authService;
    @Autowired NamedParameterJdbcTemplate namedJdbc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AppProperties appProperties;
    @Autowired TokenCryptoService tokenCrypto;
    @Autowired TransactionCategorizer categorizer;
    @Autowired DbValues dbValues;
    @Autowired PlatformTransactionManager txManager;

    private static class RefreshStubAdapter implements BankProviderAdapter {
        final AtomicInteger refreshCalls = new AtomicInteger(0);
        RuntimeException nextError = null;
        String nextAccess = "new-access-token";
        String nextRefresh = "new-refresh-token";
        long delayMs = 0;

        @Override public String getProviderCode() { return "KFTC_REFRESH_STUB"; }
        @Override public boolean supports(String bankCode) { return "KAKAOBANK".equals(bankCode); }
        @Override public boolean isMock() { return false; }
        @Override public boolean isTestbed() { return true; }
        @Override public String getRedirectUri() { return "http://localhost:18080/api/banks/oauth/callback"; }
        @Override public List<ExternalTransactionDto> fetchTransactions(UUID u, String b, LocalDate f, LocalDate t) { return List.of(); }

        @Override
        public OAuthTokens refreshAccessToken(String refreshToken) {
            refreshCalls.incrementAndGet();
            if (delayMs > 0) {
                try { Thread.sleep(delayMs); } catch (InterruptedException ignored) {}
            }
            if (nextError != null) {
                throw nextError;
            }
            return new OAuthTokens(nextAccess, nextRefresh, Instant.now().plusSeconds(7200), "SEQ-1", "login inquiry");
        }
    }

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
            CREATE TABLE bank_connections (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                provider_code VARCHAR(64) NOT NULL, bank_code VARCHAR(32) NOT NULL, bank_name VARCHAR(64) NOT NULL,
                status VARCHAR(32) NOT NULL, encrypted_credential_ref VARCHAR(500),
                auto_sync_enabled BOOLEAN NOT NULL DEFAULT FALSE, last_synced_at TIMESTAMP WITH TIME ZONE,
                last_sync_status VARCHAR(32), last_inserted_count INT NOT NULL DEFAULT 0,
                last_skipped_dup_count INT NOT NULL DEFAULT 0, failure_reason VARCHAR(500),
                is_mock BOOLEAN NOT NULL DEFAULT FALSE,
                access_token_enc VARCHAR(2000), refresh_token_enc VARCHAR(2000),
                token_expires_at TIMESTAMP WITH TIME ZONE, consent_scope VARCHAR(255),
                consent_expires_at TIMESTAMP WITH TIME ZONE, sync_cursor VARCHAR(255),
                external_user_seq_no VARCHAR(128), token_refresh_lock_until TIMESTAMP WITH TIME ZONE,
                token_refresh_lock_owner UUID, next_refresh_attempt_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE accounts (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_connection_id UUID REFERENCES bank_connections(id) ON DELETE SET NULL,
                external_account_id VARCHAR(128), name VARCHAR(100) NOT NULL, account_type VARCHAR(50) NOT NULL,
                initial_balance BIGINT NOT NULL DEFAULT 0, masked_account_number VARCHAR(64),
                is_active BOOLEAN NOT NULL DEFAULT TRUE, is_hidden BOOLEAN NOT NULL DEFAULT FALSE,
                fintech_use_num VARCHAR(128), last_synced_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE sync_jobs (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_connection_id UUID NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
                trigger_type VARCHAR(16) NOT NULL, status VARCHAR(24) NOT NULL,
                requested_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                started_at TIMESTAMP WITH TIME ZONE, finished_at TIMESTAMP WITH TIME ZONE
            );
            CREATE TABLE sync_logs (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_connection_id UUID NOT NULL REFERENCES bank_connections(id) ON DELETE CASCADE,
                sync_job_id UUID REFERENCES sync_jobs(id) ON DELETE SET NULL,
                trigger_type VARCHAR(16) NOT NULL, status VARCHAR(16) NOT NULL,
                fetched_count INT NOT NULL DEFAULT 0, inserted_count INT NOT NULL DEFAULT 0,
                skipped_duplicate_count INT NOT NULL DEFAULT 0, error_message VARCHAR(4000),
                is_mock BOOLEAN NOT NULL DEFAULT FALSE, retry_count INT NOT NULL DEFAULT 0,
                started_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                finished_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
            );
            """);
    }

    private UUID insertConn(UUID userId, String access, String refresh, Instant expiresAt) {
        UUID connId = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO bank_connections (
                id, user_id, provider_code, bank_code, bank_name, status,
                auto_sync_enabled, is_mock, access_token_enc, refresh_token_enc, token_expires_at, consent_scope
            ) VALUES (?, ?, 'KFTC_REFRESH_STUB', 'KAKAOBANK', '카카오뱅크', 'CONNECTED', FALSE, FALSE, ?, ?, ?, 'login inquiry')
            """,
            connId, userId, tokenCrypto.encrypt(access), tokenCrypto.encrypt(refresh), Timestamp.from(expiresAt)
        );
        return connId;
    }

    private BankSyncService newSvc(BankProviderAdapter adapter) {
        return new BankSyncService(namedJdbc, appProperties, List.of(adapter, new MockBankProviderAdapter()), tokenCrypto, categorizer, dbValues, 300L, txManager);
    }

    @Test
    void handlesRefreshRotationOmittedRefreshExpirationTransientErrorAndConcurrency() throws Exception {
        UUID userId = authService.signup(new SignupRequest("RefUser", "ref-" + UUID.randomUUID().toString().substring(0, 8) + "@local.test", "Pass!123456")).userId();
        RefreshStubAdapter stub = new RefreshStubAdapter();
        BankSyncService svc = newSvc(stub);

        // 1. Fresh token (>5m remaining) -> no refresh call
        UUID connId = insertConn(userId, "old-access", "old-refresh", Instant.now().plusSeconds(3600));
        assertEquals("old-access", svc.ensureValidAccessToken(userId, connId));
        assertEquals(0, stub.refreshCalls.get());

        // 2. Expiring within 5 minutes -> refresh & rotate both tokens (encrypted in DB)
        jdbc.update("UPDATE bank_connections SET token_expires_at = ? WHERE id = ?", Timestamp.from(Instant.now().plusSeconds(60)), connId);
        assertEquals("new-access-token", svc.ensureValidAccessToken(userId, connId));
        assertEquals(1, stub.refreshCalls.get());

        String encAt = jdbc.queryForObject("SELECT access_token_enc FROM bank_connections WHERE id = ?", String.class, connId);
        String encRt = jdbc.queryForObject("SELECT refresh_token_enc FROM bank_connections WHERE id = ?", String.class, connId);
        assertNotEquals("new-access-token", encAt);
        assertNotEquals("new-refresh-token", encRt);
        assertEquals("new-access-token", tokenCrypto.decrypt(encAt));
        assertEquals("new-refresh-token", tokenCrypto.decrypt(encRt));

        // 3. Omitted refresh_token in response -> preserve existing encrypted refresh token
        stub.nextAccess = "access-v3";
        stub.nextRefresh = null;
        jdbc.update("UPDATE bank_connections SET token_expires_at = ? WHERE id = ?", Timestamp.from(Instant.now().minusSeconds(10)), connId);
        assertEquals("access-v3", svc.ensureValidAccessToken(userId, connId));
        assertEquals("new-refresh-token", tokenCrypto.decrypt(
            jdbc.queryForObject("SELECT refresh_token_enc FROM bank_connections WHERE id = ?", String.class, connId)
        ));

        // 4. Transient network error -> keep CONNECTED status, set next_refresh_attempt_at backoff
        stub.nextError = new RuntimeException("timeout");
        jdbc.update("UPDATE bank_connections SET token_expires_at = ? WHERE id = ?", Timestamp.from(Instant.now().minusSeconds(10)), connId);
        int beforeTransient = stub.refreshCalls.get();
        ApiException transientEx = assertThrows(ApiException.class, () -> svc.ensureValidAccessToken(userId, connId));
        assertEquals(HttpStatus.BAD_GATEWAY, transientEx.getStatus());
        assertEquals("CONNECTED", jdbc.queryForObject("SELECT status FROM bank_connections WHERE id = ?", String.class, connId));
        assertNotNull(jdbc.queryForObject("SELECT next_refresh_attempt_at FROM bank_connections WHERE id = ?", Timestamp.class, connId));
        // Immediate retry inside backoff window must NOT call provider again
        ApiException backoffEx = assertThrows(ApiException.class, () -> svc.ensureValidAccessToken(userId, connId));
        assertEquals("OAUTH_REFRESH_BACKOFF", backoffEx.getCode());
        assertEquals(beforeTransient + 1, stub.refreshCalls.get());

        // Clear backoff to proceed to config error check
        jdbc.update("UPDATE bank_connections SET next_refresh_attempt_at = NULL WHERE id = ?", connId);

        // 5. Missing client secret -> safe 503 failure, status stays CONNECTED
        stub.nextError = new IllegalStateException("KFTC_CLIENT_SECRET missing");
        ApiException cfgEx = assertThrows(ApiException.class, () -> svc.ensureValidAccessToken(userId, connId));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, cfgEx.getStatus());
        assertEquals("CONNECTED", jdbc.queryForObject("SELECT status FROM bank_connections WHERE id = ?", String.class, connId));

        // 6. Concurrent refresh -> DB lock ensures only 1 refresh call executes
        stub.nextError = null;
        stub.nextAccess = "concurrent-access";
        stub.nextRefresh = "concurrent-refresh";
        stub.delayMs = 150;
        int beforeConcurrent = stub.refreshCalls.get();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                try { svc.ensureValidAccessToken(userId, connId); return true; }
                catch (ApiException ex) { return false; }
            });
            Future<Boolean> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                try { svc.ensureValidAccessToken(userId, connId); return true; }
                catch (ApiException ex) { return false; }
            });
            ready.await();
            go.countDown();
            f1.get();
            f2.get();
            assertEquals(beforeConcurrent + 1, stub.refreshCalls.get(), "Concurrent refresh must call provider once");
        } finally {
            pool.shutdownNow();
            stub.delayMs = 0;
        }

        // 7. Expired/revoked refresh token -> transition to EXPIRED, preserve tokens, block sync
        stub.nextError = new BankProviderAdapter.RefreshTokenExpiredException("revoked");
        jdbc.update("UPDATE bank_connections SET token_expires_at = ? WHERE id = ?", Timestamp.from(Instant.now().minusSeconds(10)), connId);
        ApiException expEx = assertThrows(ApiException.class, () -> svc.ensureValidAccessToken(userId, connId));
        assertEquals(HttpStatus.UNAUTHORIZED, expEx.getStatus());
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM bank_connections WHERE id = ?", String.class, connId));
        assertNotNull(jdbc.queryForObject("SELECT refresh_token_enc FROM bank_connections WHERE id = ?", String.class, connId));

        // EXPIRED blocks sync
        var syncLog = svc.runManualSync(userId, connId);
        assertEquals("FAILED", syncLog.status());

        // 8. Mock adapter regression
        var mockConn = svc.connectMock(userId, "TOSSBANK");
        assertTrue(mockConn.isMock());
        assertEquals("SUCCESS", svc.runManualSync(userId, mockConn.id()).status());
        svc.disconnect(userId, mockConn.id());
    }
}

package com.mymoney.bank;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.AppProperties;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import javax.sql.DataSource;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:mymoney_oauth;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "app.bank.mock-enabled=true",
    "app.email.provider-configured=false"
})
class OAuthStateAndCallbackTest {

    @Autowired DataSource dataSource;
    @Autowired AuthService authService;
    @Autowired NamedParameterJdbcTemplate namedJdbc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AppProperties appProperties;
    @Autowired TokenCryptoService tokenCrypto;
    @Autowired TransactionCategorizer categorizer;
    @Autowired DbValues dbValues;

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
                external_user_seq_no VARCHAR(128),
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
            CREATE TABLE bank_oauth_states (
                id UUID PRIMARY KEY,
                user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_code VARCHAR(32) NOT NULL,
                provider_code VARCHAR(64) NOT NULL,
                state_hash VARCHAR(128) NOT NULL UNIQUE,
                redirect_uri VARCHAR(500) NOT NULL,
                status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'CONSUMED', 'EXPIRED', 'FAILED')),
                expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
                consumed_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
            );
            """);
    }

    private static class StubKftcAdapter implements BankProviderAdapter {
        final String redirectUri;
        final AtomicInteger exchangeCount = new AtomicInteger(0);
        final String rawAccessToken = "stub-access-token-secret-value";
        final String rawRefreshToken = "stub-refresh-token-secret-value";

        StubKftcAdapter(String redirectUri) {
            this.redirectUri = redirectUri;
        }

        @Override public String getProviderCode() { return "KFTC_STUB"; }
        @Override public boolean supports(String bankCode) { return "KAKAOBANK".equals(bankCode); }
        @Override public boolean isMock() { return false; }
        @Override public boolean isTestbed() { return true; }
        @Override public String getRedirectUri() { return redirectUri; }
        @Override public List<ExternalTransactionDto> fetchTransactions(UUID u, String b, LocalDate f, LocalDate t) { return List.of(); }

        @Override
        public String buildAuthorizationUrl(UUID userId, String bankCode, String state) {
            return "https://testapi.openbanking.or.kr/oauth/2.0/authorize?response_type=code&client_id=stub&redirect_uri="
                + redirectUri + "&scope=login+inquiry&state=" + state;
        }

        @Override
        public OAuthTokens exchangeAuthorizationCode(String code) {
            exchangeCount.incrementAndGet();
            return new OAuthTokens(rawAccessToken, rawRefreshToken, Instant.now().plusSeconds(3600), "SEQ-001", "login inquiry");
        }
    }

    private static String extractState(String authorizeUrl) {
        String query = URI.create(authorizeUrl).getRawQuery();
        for (String pair : query.split("&")) {
            if (pair.startsWith("state=")) {
                return URLDecoder.decode(pair.substring("state=".length()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("state parameter missing in authorize URL");
    }

    private BankSyncService newServiceWith(BankProviderAdapter adapter) {
        return new BankSyncService(namedJdbc, appProperties, List.of(adapter, new MockBankProviderAdapter()), tokenCrypto, categorizer, dbValues);
    }

    @Test
    void oauthStateLifecycleSecurityAndTokenEncryption() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID userA = authService.signup(new SignupRequest("OAuthA", "oauth-a-" + suffix + "@local.test", "Pass!123456")).userId();
        UUID userB = authService.signup(new SignupRequest("OAuthB", "oauth-b-" + suffix + "@local.test", "Pass!123456")).userId();
        StubKftcAdapter stub = new StubKftcAdapter("http://localhost:8080/api/banks/oauth/callback");
        BankSyncService svc = newServiceWith(stub);

        // 1. Valid state generation (256-bit+, hashed in DB, raw state not stored)
        String authUrl = svc.buildOAuthAuthorizeUrl(userA, "KAKAOBANK");
        String state = extractState(authUrl);
        assertTrue(state.length() >= 43, "256-bit Base64URL state must be at least 43 chars");

        Integer rawCount = jdbc.queryForObject("SELECT COUNT(*) FROM bank_oauth_states WHERE state_hash = ?", Integer.class, state);
        assertEquals(0, rawCount, "Raw state must never be persisted in DB");

        // 2. Cross-user state rejected
        ApiException mismatch = assertThrows(ApiException.class,
            () -> svc.handleOAuthCallback("auth-code-1", state, null, userB));
        assertEquals(HttpStatus.FORBIDDEN, mismatch.getStatus());

        // 3. Valid callback consumes state and stores encrypted tokens (plaintext absent)
        var cbResult = svc.handleOAuthCallback("auth-code-1", state, null, userA);
        assertEquals("CONNECTED", cbResult.status());
        assertEquals("KAKAOBANK", cbResult.bankCode());
        assertTrue(cbResult.isTestbed());
        assertEquals(1, stub.exchangeCount.get());

        String encAt = jdbc.queryForObject(
            "SELECT access_token_enc FROM bank_connections WHERE id = ?",
            String.class, cbResult.connectionId()
        );
        String encRt = jdbc.queryForObject(
            "SELECT refresh_token_enc FROM bank_connections WHERE id = ?",
            String.class, cbResult.connectionId()
        );
        assertNotNull(encAt);
        assertNotNull(encRt);
        assertNotEquals(stub.rawAccessToken, encAt);
        assertNotEquals(stub.rawRefreshToken, encRt);
        assertEquals(stub.rawAccessToken, tokenCrypto.decrypt(encAt));
        assertEquals(stub.rawRefreshToken, tokenCrypto.decrypt(encRt));

        // 4. Reused state rejected & exchange not called again
        ApiException reused = assertThrows(ApiException.class,
            () -> svc.handleOAuthCallback("auth-code-1", state, null, null));
        assertEquals(HttpStatus.CONFLICT, reused.getStatus());
        assertEquals(1, stub.exchangeCount.get());

        // 5. Invalid/unknown state rejected
        ApiException invalid = assertThrows(ApiException.class,
            () -> svc.handleOAuthCallback("auth-code-2", "non-existent-state", null, null));
        assertEquals(HttpStatus.BAD_REQUEST, invalid.getStatus());

        // 6. Expired state rejected
        String expState = extractState(svc.buildOAuthAuthorizeUrl(userA, "KAKAOBANK"));
        jdbc.update(
            "UPDATE bank_oauth_states SET expires_at = ? WHERE user_id = ? AND status = 'PENDING'",
            Timestamp.from(Instant.now().minusSeconds(60)), userA
        );
        ApiException expired = assertThrows(ApiException.class,
            () -> svc.handleOAuthCallback("auth-code-3", expState, null, userA));
        assertEquals(HttpStatus.BAD_REQUEST, expired.getStatus());
        assertEquals("OAUTH_STATE_EXPIRED", expired.getCode());

        // 7. KFTC OAuth error parameter handled safely
        String errState = extractState(svc.buildOAuthAuthorizeUrl(userA, "KAKAOBANK"));
        ApiException providerErr = assertThrows(ApiException.class,
            () -> svc.handleOAuthCallback(null, errState, "access_denied", userA));
        assertEquals(HttpStatus.BAD_REQUEST, providerErr.getStatus());
        assertEquals("OAUTH_PROVIDER_ERROR", providerErr.getCode());
        assertEquals(1, stub.exchangeCount.get());

        // 8. Concurrent callback race -> exactly 1 succeeds, 1 fails, exchange called exactly 1 more time
        int beforeRace = stub.exchangeCount.get();
        String raceState = extractState(svc.buildOAuthAuthorizeUrl(userA, "KAKAOBANK"));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    svc.handleOAuthCallback("race-code", raceState, null, null);
                    return true;
                } catch (ApiException ex) {
                    return false;
                }
            });
            Future<Boolean> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    svc.handleOAuthCallback("race-code", raceState, null, null);
                    return true;
                } catch (ApiException ex) {
                    return false;
                }
            });
            ready.await();
            go.countDown();
            boolean r1 = f1.get();
            boolean r2 = f2.get();
            assertNotEquals(r1, r2, "Exactly one concurrent callback must succeed");
            assertEquals(beforeRace + 1, stub.exchangeCount.get());
        } finally {
            pool.shutdownNow();
        }

        // 9. Existing Mock bank connection regression check
        var mockConn = svc.connectMock(userA, "TOSSBANK");
        assertTrue(mockConn.isMock());
        assertEquals("CONNECTED", mockConn.status());
        svc.disconnect(userA, mockConn.id());
    }

    @Test
    void rejectsMissingKftcConfigAndUnapprovedProductionUrl() {
        // Missing Client ID/Secret must fail safely without Mock fallback
        KftcOpenBankingAdapter unconfigured = new KftcOpenBankingAdapter(
            "https://testapi.openbanking.or.kr", "", "", "http://localhost:8080/api/banks/oauth/callback", false
        );
        assertThrows(IllegalStateException.class,
            () -> unconfigured.buildAuthorizationUrl(UUID.randomUUID(), "KAKAOBANK", "state-123"));
        assertThrows(IllegalStateException.class,
            () -> unconfigured.exchangeAuthorizationCode("code-123"));

        // Production URL must be blocked when productionEnabled is false
        assertThrows(IllegalStateException.class, () -> new KftcOpenBankingAdapter(
            "https://openapi.openbanking.or.kr", "id", "secret", "http://localhost:8080/api/banks/oauth/callback", false
        ));
    }
}

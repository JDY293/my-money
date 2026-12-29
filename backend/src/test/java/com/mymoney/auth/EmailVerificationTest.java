package com.mymoney.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.mymoney.auth.AuthDtos.LoginRequest;
import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.common.ApiException;
import com.mymoney.config.JwtService;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:mymoney_email_verify;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "spring.mail.host=smtp.gmail.com",
    "spring.mail.port=587",
    "spring.mail.username=noreply@mymoney.test",
    "spring.mail.password=fake-app-password-for-test",
    "app.public-url=https://jdy293.github.io/my-money",
    "app.email.provider-configured=true",
    "app.email.from=noreply@mymoney.test",
    "app.email.resend-cooldown-seconds=60",
    "app.email.resend-email-max-per-hour=5",
    "app.email.resend-ip-max-per-hour=20",
    "app.bank.mock-enabled=true"
})
class EmailVerificationTest {

    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired AuthService authService;
    @Autowired EmailDeliveryService emailDeliveryService;
    @Autowired JwtService jwtService;

    @MockitoBean JavaMailSender javaMailSender;

    @BeforeEach
    void initSchemaAndMocks() {
        reset(javaMailSender);
        when(javaMailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));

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
            """);
    }

    @Test
    void signupSendsMockSmtpAndStoresHashedTokenAndBlocksUnverifiedLogin() {
        var res = authService.signup(new SignupRequest("신규유저", "new@example.com", "password123"), "10.0.0.1");
        assertTrue(res.emailSent());
        assertEquals("SENT", res.emailStatus());
        assertNull(res.devVerificationToken());
        verify(javaMailSender, times(1)).send(any(MimeMessage.class));

        Boolean verified = jdbcTemplate.queryForObject(
            "SELECT email_verified FROM users WHERE id = ?",
            Boolean.class,
            res.userId()
        );
        assertFalse(Boolean.TRUE.equals(verified));

        String storedHash = jdbcTemplate.queryForObject(
            "SELECT token_hash FROM verification_tokens WHERE user_id = ? AND token_type = 'EMAIL_VERIFY'",
            String.class,
            res.userId()
        );
        assertNotNull(storedHash);
        assertEquals(64, storedHash.length());

        // Login must be blocked and must not create refresh token
        ApiException ex = assertThrows(
            ApiException.class,
            () -> authService.login(new LoginRequest("new@example.com", "password123", "Web"))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("EMAIL_NOT_VERIFIED", ex.getCode());

        Integer refreshCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?",
            Integer.class,
            res.userId()
        );
        assertEquals(0, refreshCount);
    }

    @Test
    void duplicateEmailSignupIsRejected() {
        authService.signup(new SignupRequest("User1", "dup@example.com", "password123"), "10.0.0.1");
        ApiException ex = assertThrows(
            ApiException.class,
            () -> authService.signup(new SignupRequest("User2", "dup@example.com", "password123"), "10.0.0.2")
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals("EMAIL_EXISTS", ex.getCode());
    }

    @Test
    void validTokenVerifiesUserAllowsLoginAndRejectsTokenReuse() {
        var res = authService.signup(new SignupRequest("유저", "verify@example.com", "password123"), "10.0.0.1");
        String rawToken = insertKnownToken(res.userId(), Instant.now().plusSeconds(3600), null);

        var verifyRes = authService.verifyEmail(rawToken);
        assertEquals("VERIFIED", verifyRes.status());

        // Reuse must fail
        ApiException reusedEx = assertThrows(ApiException.class, () -> authService.verifyEmail(rawToken));
        assertEquals("TOKEN_USED", reusedEx.getCode());

        // Login now succeeds
        var login = authService.login(new LoginRequest("verify@example.com", "password123", "Web"));
        assertTrue(login.response().user().emailVerified());
        assertNotNull(login.response().accessToken());
        assertNotNull(login.rawRefreshToken());
    }

    @Test
    void expiredAndInvalidTokensAreRejected() {
        var res = authService.signup(new SignupRequest("만료유저", "exp@example.com", "password123"), "10.0.0.1");
        String expiredToken = insertKnownToken(res.userId(), Instant.now().minusSeconds(60), null);

        ApiException expiredEx = assertThrows(ApiException.class, () -> authService.verifyEmail(expiredToken));
        assertEquals("TOKEN_EXPIRED", expiredEx.getCode());

        ApiException invalidEx = assertThrows(ApiException.class, () -> authService.verifyEmail("non-existent-token"));
        assertEquals("INVALID_TOKEN", invalidEx.getCode());
    }

    @Test
    void resendInvalidatesOldTokenAndEnforcesCooldownAndLimits() {
        var res = authService.signup(new SignupRequest("재발송", "resend@example.com", "password123"), "10.0.0.10");
        String oldToken = insertKnownToken(res.userId(), Instant.now().plusSeconds(3600), null);

        // Immediately resending must hit 60s cooldown
        ApiException cooldownEx = assertThrows(
            ApiException.class,
            () -> authService.resendVerification("resend@example.com", "10.0.0.10")
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, cooldownEx.getStatus());
        assertEquals("RESEND_COOLDOWN", cooldownEx.getCode());

        // Backdate send log past cooldown and resend
        jdbcTemplate.update(
            "UPDATE email_verification_send_logs SET created_at = ? WHERE email = ?",
            Timestamp.from(Instant.now().minusSeconds(120)),
            "resend@example.com"
        );
        var resendRes = authService.resendVerification("resend@example.com", "10.0.0.10");
        assertTrue(resendRes.emailSent());
        assertEquals("SENT", resendRes.status());

        // Previous unused token must now be invalidated
        ApiException oldEx = assertThrows(ApiException.class, () -> authService.verifyEmail(oldToken));
        assertEquals("TOKEN_USED", oldEx.getCode());

        // Backdate resend #1 log past cooldown and exceed email hourly limit (5)
        jdbcTemplate.update(
            "UPDATE email_verification_send_logs SET created_at = ? WHERE email = ?",
            Timestamp.from(Instant.now().minusSeconds(120)),
            "resend@example.com"
        );
        for (int i = 0; i < 3; i++) {
            jdbcTemplate.update(
                "INSERT INTO email_verification_send_logs (id, user_id, email, client_ip, send_type, status, created_at) VALUES (?, ?, ?, ?, 'EMAIL_VERIFY', 'SENT', ?)",
                UUID.randomUUID(), res.userId(), "resend@example.com", "10.0.0.10", Timestamp.from(Instant.now().minusSeconds(120))
            );
        }
        ApiException rateEx = assertThrows(
            ApiException.class,
            () -> authService.resendVerification("resend@example.com", "10.0.0.10")
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rateEx.getStatus());
        assertEquals("RESEND_RATE_LIMITED", rateEx.getCode());
    }

    @Test
    void ipHourlyLimitBlocksExcessiveResends() {
        String ip = "192.0.2.55";
        for (int i = 0; i < 20; i++) {
            jdbcTemplate.update(
                "INSERT INTO email_verification_send_logs (id, user_id, email, client_ip, send_type, status, created_at) VALUES (?, NULL, ?, ?, 'EMAIL_VERIFY', 'SENT', ?)",
                UUID.randomUUID(), "other" + i + "@example.com", ip, Timestamp.from(Instant.now().minusSeconds(120))
            );
        }
        ApiException ex = assertThrows(
            ApiException.class,
            () -> authService.resendVerification("fresh@example.com", ip)
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
        assertEquals("RESEND_IP_RATE_LIMITED", ex.getCode());
    }

    @Test
    void smtpFailureKeepsUserUnverifiedAndAllowsExistingVerifiedUserLogin() {
        var existing = authService.signup(new SignupRequest("기존유저", "existing@example.com", "password123"), "10.0.0.1");
        jdbcTemplate.update("UPDATE users SET email_verified = TRUE WHERE id = ?", existing.userId());

        // Simulate SMTP outage
        doThrow(new MailSendException("SMTP down")).when(javaMailSender).send(any(MimeMessage.class));

        // Existing verified user must still log in normally during SMTP outage
        var login = authService.login(new LoginRequest("existing@example.com", "password123", "Web"));
        assertNotNull(login.response().accessToken());

        // New signup when SMTP fails keeps account unverified with EMAIL_SEND_FAILED status
        var newUser = authService.signup(new SignupRequest("장애유저", "fail@example.com", "password123"), "10.0.0.2");
        assertFalse(newUser.emailSent());
        assertEquals("EMAIL_SEND_FAILED", newUser.emailStatus());
        Boolean verified = jdbcTemplate.queryForObject(
            "SELECT email_verified FROM users WHERE id = ?",
            Boolean.class,
            newUser.userId()
        );
        assertFalse(Boolean.TRUE.equals(verified));
    }

    @Test
    void unverifiedUserCannotRotateRefreshToken() {
        var user = authService.signup(new SignupRequest("미인증", "unvrefresh@example.com", "password123"), "10.0.0.1");
        String rawRefresh = JwtService.generateOpaqueToken();
        jdbcTemplate.update(
            """
            INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, device_label, expires_at)
            VALUES (?, ?, ?, ?, 'Web', ?)
            """,
            UUID.randomUUID(), user.userId(), JwtService.sha256Hex(rawRefresh), UUID.randomUUID(),
            Timestamp.from(Instant.now().plusSeconds(3600))
        );

        ApiException ex = assertThrows(ApiException.class, () -> authService.refresh(rawRefresh));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("EMAIL_NOT_VERIFIED", ex.getCode());
    }

    private String insertKnownToken(UUID userId, Instant expiresAt, Instant usedAt) {
        String raw = JwtService.generateOpaqueToken();
        jdbcTemplate.update(
            """
            INSERT INTO verification_tokens (id, user_id, token_type, token_hash, expires_at, used_at)
            VALUES (?, ?, 'EMAIL_VERIFY', ?, ?, ?)
            """,
            UUID.randomUUID(), userId, JwtService.sha256Hex(raw),
            Timestamp.from(expiresAt), usedAt == null ? null : Timestamp.from(usedAt)
        );
        return raw;
    }
}

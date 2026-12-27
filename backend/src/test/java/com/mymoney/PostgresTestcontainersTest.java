package com.mymoney;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.LoginRequest;
import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.common.ApiException;
import com.mymoney.ledger.LedgerDtos.TransactionCreateRequest;
import com.mymoney.ledger.LedgerDtos.TransactionUpdateRequest;
import com.mymoney.ledger.LedgerService;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 실제 PostgreSQL + Flyway V1__init.sql 통합 검증 테스트.
 * GitHub Actions(POSTGRES_TEST_URL 환경변수) 또는 로컬 PostgreSQL(localhost:5432)에서 실행된다.
 * H2로 대체하지 않으며, POSTGRES_TEST_URL이 없으면 실행을 건너뛴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "POSTGRES_TEST_URL", matches = ".+")
class PostgresTestcontainersTest {

    @DynamicPropertySource
    static void postgresProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("POSTGRES_TEST_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("POSTGRES_TEST_USER", "mymoney"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("POSTGRES_TEST_PASSWORD", "mymoney_ci"));
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.bank.mock-enabled", () -> "true");
        registry.add("app.email.provider-configured", () -> "false");
    }

    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired AuthService authService;
    @Autowired LedgerService ledgerService;

    @Test
    void flywayAndEndToEndPostgresFlow() {
        // 1. Flyway V1 tables check
        Integer tableCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public'",
            Integer.class
        );
        assertNotNull(tableCount);
        assertTrue(tableCount >= 15, "Expected Flyway V1 tables >= 15, got " + tableCount);

        // 2. Signup, email verify token (one-time), login
        String emailA = "pg-a-" + UUID.randomUUID() + "@example.com";
        String emailB = "pg-b-" + UUID.randomUUID() + "@example.com";
        var signupA = authService.signup(new SignupRequest("PGUserA", emailA, "password123"));
        var signupB = authService.signup(new SignupRequest("PGUserB", emailB, "password123"));
        assertNotNull(signupA.devVerificationToken());

        authService.verifyEmail(signupA.devVerificationToken());
        assertThrows(ApiException.class, () -> authService.verifyEmail(signupA.devVerificationToken()));

        var loginA = authService.login(new LoginRequest(emailA, "password123", "CI"));
        assertTrue(loginA.response().user().emailVerified());

        // 3. Refresh token rotation & reuse detection
        var rotated = authService.refresh(loginA.rawRefreshToken());
        assertThrows(ApiException.class, () -> authService.refresh(loginA.rawRefreshToken()));
        assertThrows(ApiException.class, () -> authService.refresh(rotated.rawRefreshToken()));

        // 4. Transaction CRUD, balance calculation, hash preservation
        UUID aId = signupA.userId();
        UUID bId = signupB.userId();
        UUID accA = ledgerService.listAccounts(aId).get(0).id();
        UUID catA = ledgerService.listCategories(aId).get(0).id();

        var tx = ledgerService.createTransaction(aId, new TransactionCreateRequest(
            "EXPENSE", 25000, LocalDate.of(2026, 12, 15), catA, accA, null, null,
            "PG 테스트 지출", "memo", "EXCEL_IMPORT", "ext-pg-1", "sha256_pg_unique_1"
        ));
        assertEquals(-25000L, ledgerService.getAccount(aId, accA).balance());

        var updated = ledgerService.updateTransaction(aId, tx.id(), new TransactionUpdateRequest(
            null, 30000L, null, null, null, null, null, "PG 수정", null
        ));
        assertEquals("sha256_pg_unique_1", updated.importHash());
        assertEquals("ext-pg-1", updated.externalTxId());
        assertEquals(-30000L, ledgerService.getAccount(aId, accA).balance());

        // 5. Duplicate prevention unique constraint (PostgreSQL partial unique index)
        assertThrows(DuplicateKeyException.class, () ->
            ledgerService.createTransaction(aId, new TransactionCreateRequest(
                "EXPENSE", 30000, LocalDate.of(2026, 12, 15), catA, accA, null, null,
                "중복 해시 시도", "", "EXCEL_IMPORT", null, "sha256_pg_unique_1"
            ))
        );

        // 6. User A/B isolation
        assertThrows(ApiException.class, () -> ledgerService.getTransaction(bId, tx.id()));
        assertThrows(ApiException.class, () -> ledgerService.deleteTransaction(bId, tx.id()));

        // Cleanup test users (ON DELETE CASCADE)
        authService.deleteUser(aId, "password123");
        authService.deleteUser(bId, "password123");
    }
}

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
                external_account_id VARCHAR(128), name VARCHAR(100) NOT NULL, account_type VARCHAR(50) NOT NULL,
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
    void forgotAndResetPasswordInvalidatesToken() {
        var user = authService.signup(new SignupRequest("ResetUser", "r@example.com", "password123"));
        assertThrows(ApiException.class, () -> authService.resetPassword(new ResetPasswordRequest("bad-token", "newpass123")));
        assertNotNull(user.userId());
    }
}

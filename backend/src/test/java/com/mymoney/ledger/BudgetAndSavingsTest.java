package com.mymoney.ledger;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.ledger.LedgerDtos.AccountUpsertRequest;
import com.mymoney.ledger.LedgerDtos.BudgetUpsertRequest;
import com.mymoney.ledger.LedgerDtos.SavingsGoalUpsertRequest;
import com.mymoney.ledger.LedgerDtos.TransactionCreateRequest;
import com.mymoney.ledger.LedgerDtos.TransactionDto;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
    "spring.datasource.url=jdbc:h2:mem:mymoney_budget_sav;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "app.bank.mock-enabled=true",
    "app.email.provider-configured=false"
})
class BudgetAndSavingsTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService authService;
    @Autowired LedgerService ledger;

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
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE accounts (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_connection_id UUID REFERENCES bank_connections(id) ON DELETE SET NULL,
                external_account_id VARCHAR(128), bank_code VARCHAR(32), name VARCHAR(100) NOT NULL,
                account_type VARCHAR(50) NOT NULL, initial_balance BIGINT NOT NULL DEFAULT 0,
                masked_account_number VARCHAR(64), is_active BOOLEAN NOT NULL DEFAULT TRUE,
                is_hidden BOOLEAN NOT NULL DEFAULT FALSE, last_synced_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE transactions (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, amount BIGINT NOT NULL, tx_date DATE NOT NULL,
                category_id UUID, account_id UUID, from_account_id UUID, to_account_id UUID,
                recurring_rule_id UUID, title VARCHAR(200) NOT NULL DEFAULT '', memo VARCHAR(2000) NOT NULL DEFAULT '',
                source_type VARCHAR(24) NOT NULL DEFAULT 'MANUAL', external_tx_id VARCHAR(160), import_hash VARCHAR(128),
                tx_status VARCHAR(16) NOT NULL DEFAULT 'NORMAL', original_tx_id UUID,
                category_source VARCHAR(16) NOT NULL DEFAULT 'USER', category_confidence INT NOT NULL DEFAULT 100,
                counterparty_name VARCHAR(200), payment_method VARCHAR(64) NOT NULL DEFAULT 'CASH',
                payment_method_name VARCHAR(40), deleted_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE budgets (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                year_month VARCHAR(7) NOT NULL, category_id UUID, amount BIGINT NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE savings_goals (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                name VARCHAR(100) NOT NULL, target_amount BIGINT NOT NULL,
                current_amount BIGINT NOT NULL DEFAULT 0, target_date DATE,
                is_completed BOOLEAN NOT NULL DEFAULT FALSE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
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
                send_type VARCHAR(32) NOT NULL DEFAULT 'EMAIL_VERIFY', status VARCHAR(32) NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            """);
    }

    private TransactionDto tx(UUID id, String type, long amount, LocalDate date, UUID accountId, String status) {
        return new TransactionDto(
            id, type, amount, date, null, accountId, null, null, null,
            "", "", "ANDROID_NOTIFICATION", null, null,
            status, null, "AUTO", 50, null,
            "CASH", null, null, null
        );
    }

    @Test
    void internalTransferPairDetectionIsStrictOneToOneAndConservative() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID inactive = UUID.randomUUID();
        LocalDate d = LocalDate.of(2026, 12, 31);

        UUID expPair = UUID.randomUUID();
        UUID incPair = UUID.randomUUID();
        UUID expSecondSameAmt = UUID.randomUUID();
        UUID expExternal = UUID.randomUUID();
        UUID expUnlinked = UUID.randomUUID();
        UUID incInactive = UUID.randomUUID();
        UUID expToInactive = UUID.randomUUID();
        UUID expCanceledInc = UUID.randomUUID();
        UUID incCanceled = UUID.randomUUID();
        UUID expCardSameAmt = UUID.randomUUID();
        UUID incSameAmtAsCard = UUID.randomUUID();

        TransactionDto cardExp = new TransactionDto(
            expCardSameAmt, "EXPENSE", 15000, d, null, a1, null, null, null,
            "카드 결제 15,000원", "", "ANDROID_NOTIFICATION", null, null,
            "NORMAL", null, "AUTO", 50, "카드 결제 15,000원",
            "CASH", null, null, null
        );

        // 1. Strict bidirectional uniqueness: when 2 expenses share (date, 50000) with 1 income,
        //    treat as ambiguous and exclude NEITHER (never arbitrarily pick one).
        List<TransactionDto> ambiguousTxs = List.of(
            tx(expPair, "EXPENSE", 50000, d, a1, "NORMAL"),
            tx(incPair, "INCOME", 50000, d, a2, "NORMAL"),
            tx(expSecondSameAmt, "EXPENSE", 50000, d, a1, "NORMAL"),
            tx(expExternal, "EXPENSE", 12000, d, a1, "NORMAL"),
            tx(expUnlinked, "EXPENSE", 50000, d, null, "NORMAL"),
            tx(expToInactive, "EXPENSE", 7000, d, a1, "NORMAL"),
            tx(incInactive, "INCOME", 7000, d, inactive, "NORMAL"),
            tx(expCanceledInc, "EXPENSE", 9000, d, a1, "NORMAL"),
            tx(incCanceled, "INCOME", 9000, d, a2, "CANCELED"),
            cardExp,
            tx(incSameAmtAsCard, "INCOME", 15000, d, a2, "NORMAL")
        );
        Set<UUID> ambExcluded = LedgerService.findInternalTransferExpenseIds(ambiguousTxs, Set.of(), Set.of(a1, a2));
        assertTrue(ambExcluded.isEmpty(), "Ambiguous multi-expense and card payment pairs must NOT be excluded");

        // 2. Unambiguous single 1-to-1 pair on different active accounts -> excluded cleanly!
        List<TransactionDto> uniqueTxs = List.of(
            tx(expPair, "EXPENSE", 50000, d, a1, "NORMAL"),
            tx(incPair, "INCOME", 50000, d, a2, "NORMAL"),
            tx(expExternal, "EXPENSE", 12000, d, a1, "NORMAL"),
            tx(expToInactive, "EXPENSE", 7000, d, a1, "NORMAL"),
            tx(incInactive, "INCOME", 7000, d, inactive, "NORMAL"),
            tx(expCanceledInc, "EXPENSE", 9000, d, a1, "NORMAL"),
            tx(incCanceled, "INCOME", 9000, d, a2, "CANCELED"),
            cardExp,
            tx(incSameAmtAsCard, "INCOME", 15000, d, a2, "NORMAL")
        );
        Set<UUID> excluded = LedgerService.findInternalTransferExpenseIds(uniqueTxs, Set.of(), Set.of(a1, a2));
        assertEquals(Set.of(expPair), excluded);
        assertFalse(excluded.contains(expExternal));
        assertFalse(excluded.contains(expToInactive));
        assertFalse(excluded.contains(expCanceledInc));
        assertFalse(excluded.contains(expCardSameAmt));
    }

    @Test
    void budgetExcludesOwnAccountTransferPairAndDashboardSyncsSavingsWithActiveNetWorth() {
        UUID u = authService.signup(new SignupRequest("BS", "bs@example.com", "password123")).userId();
        var accA = ledger.createAccount(u, new AccountUpsertRequest("카카오", "입출금 통장", 300_000, "KAKAOBANK", "1111"));
        var accB = ledger.createAccount(u, new AccountUpsertRequest("우리", "입출금 통장", 200_000, "WOORI", "2222"));
        LocalDate d = LocalDate.of(2026, 12, 31);
        String ym = "2026-12";

        ledger.saveMonthBudget(u, new BudgetUpsertRequest(ym, 100_000));
        // External expense (counted)
        ledger.createTransaction(u, new TransactionCreateRequest("EXPENSE", 30_000, d, null, accA.id(), null, null, "외부식비", "", "MANUAL", null, null));
        // Own-account internal transfer pair (excluded from budget, rows preserved!)
        ledger.createTransaction(u, new TransactionCreateRequest("EXPENSE", 50_000, d, null, accA.id(), null, null, "이체출금", "", "MANUAL", null, null));
        ledger.createTransaction(u, new TransactionCreateRequest("INCOME", 50_000, d, null, accB.id(), null, null, "이체입금", "", "MANUAL", null, null));

        var budget = ledger.getMonthBudget(u, ym);
        assertEquals(30_000, budget.spent());
        assertEquals(70_000, budget.remaining());
        assertEquals(30, budget.usageRate());
        // Raw transactions strictly preserved
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE user_id = ?", Integer.class, u));

        // Savings goal with stale manual currentAmount=10,000 and target=400,000
        var goal = ledger.createSavingsGoal(u, new SavingsGoalUpsertRequest("비상금", 400_000, 10_000, null));
        var dash1 = ledger.getDashboard(u, ym);
        // Active net worth = (300,000 - 30,000 - 50,000) + (200,000 + 50,000) = 470,000 > target 400,000
        assertEquals(470_000, dash1.totalNetWorth());
        assertEquals(dash1.totalNetWorth(), dash1.savingsTotalCurrent());
        assertEquals(100, dash1.savingsRate()); // Capped at 100%!
        // Stored manual currentAmount preserved untouched!
        assertEquals(10_000, jdbc.queryForObject("SELECT current_amount FROM savings_goals WHERE id = ?", Long.class, goal.id()));

        // Adding a new active account automatically updates dashboard savingsTotalCurrent
        ledger.createAccount(u, new AccountUpsertRequest("IBK", "입출금 통장", 30_000, "IBK", "3333"));
        var dash2 = ledger.getDashboard(u, ym);
        assertEquals(500_000, dash2.totalNetWorth());
        assertEquals(500_000, dash2.savingsTotalCurrent());
        assertEquals(100, dash2.savingsRate());

        // Deactivating accB removes it from active net worth & savingsTotalCurrent
        jdbc.update("UPDATE accounts SET is_active = FALSE WHERE id = ?", accB.id());
        var dash3 = ledger.getDashboard(u, ym);
        assertEquals(250_000, dash3.totalNetWorth());
        assertEquals(250_000, dash3.savingsTotalCurrent());
        assertEquals(63, dash3.savingsRate()); // 250,000 / 400,000 = 62.5% -> 63%
    }

    @Test
    void expectedUsageRateAndDashboardInternalTransferExclusion() {
        // Formula checks
        assertEquals(40, LedgerService.computeExpectedUsageRate(1_200_000, 3_000_000));
        assertEquals(120, LedgerService.computeExpectedUsageRate(3_600_000, 3_000_000));
        assertEquals(0, LedgerService.computeExpectedUsageRate(500_000, 0));
        assertEquals(0, LedgerService.computeExpectedUsageRate(0, 0));

        // End-to-end Dashboard excludes 1:1 internal transfer pair from BOTH monthIncome and monthExpense
        UUID u = authService.signup(new SignupRequest("EXP", "exp@example.com", "password123")).userId();
        var accA = ledger.createAccount(u, new AccountUpsertRequest("카카오", "입출금 통장", 1_000_000, "KAKAOBANK", "1111"));
        var accB = ledger.createAccount(u, new AccountUpsertRequest("우리", "입출금 통장", 500_000, "WOORI", "2222"));
        LocalDate d = LocalDate.of(2026, 12, 31);
        String ym = "2026-12";

        // External income 3,000,000 + External expense 1,200,000
        ledger.createTransaction(u, new TransactionCreateRequest("INCOME", 3_000_000, d, null, accA.id(), null, null, "급여", "", "MANUAL", null, null));
        ledger.createTransaction(u, new TransactionCreateRequest("EXPENSE", 1_200_000, d, null, accA.id(), null, null, "생활비", "", "MANUAL", null, null));
        // Internal transfer pair 500,000 (excluded from BOTH monthIncome and monthExpense)
        ledger.createTransaction(u, new TransactionCreateRequest("EXPENSE", 500_000, d, null, accA.id(), null, null, "계좌이체 출금", "", "MANUAL", null, null));
        ledger.createTransaction(u, new TransactionCreateRequest("INCOME", 500_000, d, null, accB.id(), null, null, "계좌이체 입금", "", "MANUAL", null, null));
        // Canceled expense (excluded)
        var canceled = ledger.createTransaction(u, new TransactionCreateRequest("EXPENSE", 200_000, d, null, accA.id(), null, null, "취소거래", "", "MANUAL", null, null));
        jdbc.update("UPDATE transactions SET tx_status = 'CANCELED' WHERE id = ?", canceled.id());

        var dash = ledger.getDashboard(u, ym);
        assertEquals(3_000_000, dash.monthIncome());
        assertEquals(1_200_000, dash.monthExpense());
        assertEquals(40, LedgerService.computeExpectedUsageRate(dash.monthExpense(), dash.monthIncome()));
    }
}

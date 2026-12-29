package com.mymoney.ledger;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class LedgerDtos {
    private LedgerDtos() {}

    public record AccountDto(
        UUID id,
        String name,
        String accountType,
        long initialBalance,
        long balance,
        boolean isActive,
        boolean isHidden,
        UUID bankConnectionId,
        String bankCode,
        String bankName,
        String maskedAccountNumber,
        Instant lastSyncedAt,
        Instant createdAt
    ) {}

    public record AccountUpsertRequest(
        @NotBlank String name,
        @NotBlank String accountType,
        long initialBalance,
        String bankCode,
        String maskedAccountNumber
    ) {
        public AccountUpsertRequest(String name, String accountType, long initialBalance) {
            this(name, accountType, initialBalance, null, null);
        }
    }

    public record AccountActiveRequest(boolean isActive) {}

    public record AccountHiddenRequest(boolean isHidden) {}

    public record CategoryDto(
        UUID id,
        String name,
        String txType,
        String color,
        boolean isDefault,
        long transactionCount
    ) {}

    public record CategoryCreateRequest(
        @NotBlank String name,
        @NotBlank String txType,
        @NotBlank String color
    ) {}

    public record CategoryUpdateRequest(
        @NotBlank String name,
        @NotBlank String color
    ) {}

    public record TransactionDto(
        UUID id,
        String txType,
        long amount,
        LocalDate txDate,
        UUID categoryId,
        UUID accountId,
        UUID fromAccountId,
        UUID toAccountId,
        UUID recurringRuleId,
        String title,
        String memo,
        String sourceType,
        String externalTxId,
        String importHash,
        String txStatus,
        UUID originalTxId,
        String categorySource,
        int categoryConfidence,
        String paymentMethod,
        String paymentMethodName,
        Instant deletedAt,
        Instant createdAt,
        Instant updatedAt
    ) {}

    public record TransactionCreateRequest(
        @NotBlank String txType,
        @Min(1) long amount,
        @NotNull LocalDate txDate,
        UUID categoryId,
        UUID accountId,
        UUID fromAccountId,
        UUID toAccountId,
        String title,
        String memo,
        String sourceType,
        String externalTxId,
        String importHash
    ) {}

    public record TransactionUpdateRequest(
        String txType,
        @Min(1) Long amount,
        LocalDate txDate,
        UUID categoryId,
        UUID accountId,
        UUID fromAccountId,
        UUID toAccountId,
        String title,
        String memo
    ) {}

    public record ImportCandidateDto(
        String tempId,
        boolean selected,
        boolean isDuplicate,
        String importHash,
        String sourceType,
        String dateTime,
        LocalDate txDate,
        String txType,
        long amount,
        String title,
        String memo,
        String txKind,
        UUID accountId,
        UUID categoryId
    ) {}

    public record ImportCommitResultDto(int insertedCount, int skippedDuplicateCount) {}

    public record BudgetDto(
        UUID id,
        String yearMonth,
        UUID categoryId,
        long amount,
        long spent,
        long remaining,
        int usageRate
    ) {}

    public record BudgetUpsertRequest(
        @NotBlank String yearMonth,
        @Min(0) long amount
    ) {}

    public record RecurringRuleDto(
        UUID id,
        String txType,
        String title,
        long amount,
        UUID categoryId,
        UUID accountId,
        String frequency,
        LocalDate startDate,
        LocalDate endDate,
        LocalDate nextDate,
        boolean isActive
    ) {}

    public record RecurringRuleCreateRequest(
        @NotBlank String txType,
        @NotBlank String title,
        @Min(1) long amount,
        UUID categoryId,
        UUID accountId,
        @NotBlank String frequency,
        @NotNull LocalDate startDate,
        LocalDate endDate
    ) {}

    public record RecurringOccurrenceDto(
        UUID id,
        UUID recurringRuleId,
        String title,
        String txType,
        long amount,
        LocalDate scheduledDate,
        String status,
        UUID transactionId
    ) {}

    public record SavingsGoalDto(
        UUID id,
        String name,
        long targetAmount,
        long currentAmount,
        LocalDate targetDate,
        boolean isCompleted
    ) {}

    public record SavingsGoalUpsertRequest(
        @NotBlank String name,
        @Min(1) long targetAmount,
        @Min(0) long currentAmount,
        LocalDate targetDate
    ) {}

    public record MonthlyPointDto(
        String yearMonth,
        String label,
        long income,
        long expense,
        long net,
        long assets
    ) {}

    public record CategoryBreakdownDto(
        UUID categoryId,
        String name,
        String color,
        long amount,
        int percentage
    ) {}

    public record BankSummaryDto(
        int totalSupported,
        int connectedCount,
        int issueCount,
        Instant lastSyncedAt,
        boolean isMockMode
    ) {}

    public record DashboardSummaryDto(
        String yearMonth,
        long totalNetWorth,
        long totalAccountBalance,
        long monthIncome,
        long monthExpense,
        long monthNet,
        BudgetDto budget,
        long savingsTotalTarget,
        long savingsTotalCurrent,
        int savingsRate,
        List<TransactionDto> recentTransactions,
        List<AccountDto> accountBalances,
        List<MonthlyPointDto> assetTrend,
        List<CategoryBreakdownDto> categorySummary,
        BankSummaryDto bankSummary
    ) {}

    public record OriginalLinkRequest(
        @NotNull UUID originalTxId
    ) {}

    public record AccountLinkRequest(
        @NotNull UUID accountId
    ) {}

    public record StatisticsSummaryDto(
        String yearMonth,
        long monthIncome,
        long monthExpense,
        long monthNet,
        int savingRate,
        long momExpenseDiff,
        long yearIncome,
        long yearExpense,
        List<CategoryBreakdownDto> expenseCategories,
        List<CategoryBreakdownDto> incomeCategories,
        List<MonthlyPointDto> last6Months,
        List<MonthlyPointDto> last12Months
    ) {}
}

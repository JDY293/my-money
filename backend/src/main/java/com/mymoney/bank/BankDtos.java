package com.mymoney.bank;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class BankDtos {
    private BankDtos() {}

    public record BankCatalogItemDto(
        String code,
        String name,
        String shortLabel,
        String brandColor,
        String status,
        int connectedAccountCount,
        UUID connectionId,
        Instant lastSyncedAt,
        String statusNote
    ) {}

    public record BankConnectionDto(
        UUID id,
        String bankCode,
        String bankName,
        String status,
        boolean autoSyncEnabled,
        int connectedAccountCount,
        Instant lastSyncedAt,
        String lastSyncStatus,
        int lastInsertedCount,
        int lastSkippedDuplicateCount,
        String failureReason,
        boolean isMock
    ) {}

    public record SyncLogDto(
        UUID id,
        UUID bankConnectionId,
        String bankName,
        String triggerType,
        String status,
        int fetchedCount,
        int insertedCount,
        int skippedDuplicateCount,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt,
        boolean isMock
    ) {}

    public record ExternalTransactionDto(
        String externalTxId,
        LocalDate txDate,
        String txType,
        long amount,
        String title,
        String memo,
        String txStatus,
        String originalExternalTxId,
        String counterpartyName,
        Long balanceAfter,
        String externalAccountId
    ) {
        public ExternalTransactionDto(
            String externalTxId,
            LocalDate txDate,
            String txType,
            long amount,
            String title,
            String memo
        ) {
            this(externalTxId, txDate, txType, amount, title, memo, "NORMAL", null, title, null, null);
        }
    }
}

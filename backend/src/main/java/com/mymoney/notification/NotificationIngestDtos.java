package com.mymoney.notification;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class NotificationIngestDtos {
    private NotificationIngestDtos() {}

    public record PairingCodeIssueResponse(
        String pairingCode,
        Instant expiresAt
    ) {}

    public record DevicePairRequest(
        @NotBlank @Size(min = 6, max = 64) String pairingCode,
        @NotBlank @Size(min = 1, max = 120) String deviceName
    ) {}

    public record DevicePairResponse(
        UUID deviceId,
        String deviceName,
        String deviceToken,
        Instant createdAt
    ) {}

    public record DeviceSummaryDto(
        UUID id,
        String deviceName,
        String platform,
        String status,
        Instant lastSeenAt,
        Instant revokedAt,
        Instant createdAt
    ) {}

    public record RevokeDeviceRequest(
        @NotNull UUID deviceId
    ) {}

    public record IngestTransactionRequest(
        @NotBlank @Size(min = 1, max = 160) String eventId,
        @NotBlank @Size(min = 1, max = 32) String bankCode,
        @NotBlank String txType,
        @Min(1) long amount,
        @NotNull LocalDate occurredDate,
        @Size(max = 200) String counterparty,
        @Size(max = 500) String memo,
        @Size(max = 16) String txStatus
    ) {
        public IngestTransactionRequest(
            String eventId,
            String bankCode,
            String txType,
            long amount,
            LocalDate occurredDate,
            String counterparty,
            String memo
        ) {
            this(eventId, bankCode, txType, amount, occurredDate, counterparty, memo, null);
        }
    }

    public record IngestTransactionResponse(
        String status,
        UUID transactionId,
        boolean duplicate,
        boolean needsReview,
        int categoryConfidence
    ) {}

    public record IngestStatusDto(
        boolean enabled,
        int activeDeviceCount,
        long ingestedTransactionCount,
        Instant lastDeviceSeenAt
    ) {}
}

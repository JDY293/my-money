package com.mymoney.policy;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PolicyDtos {
    private PolicyDtos() {}

    public record PolicyDocumentDto(
        String code,
        String title,
        String version,
        String effectiveDate,
        boolean required,
        String summary,
        String path
    ) {}

    public record CurrentPoliciesResponse(
        String operatorType,
        String operatorName,
        String serviceScope,
        String privacyContactEmail,
        boolean privacyContactConfigured,
        int emailSendLogRetentionDays,
        int trashRetentionDays,
        List<PolicyDocumentDto> policies
    ) {}

    public record ConsentEventDto(
        UUID id,
        String consentCode,
        String policyVersion,
        String action,
        String source,
        Instant occurredAt
    ) {}

    public record ConsentStatusDto(
        String code,
        String title,
        String version,
        boolean required,
        boolean agreed,
        Instant agreedAt,
        String source,
        String summary,
        String path
    ) {}

    public record UserConsentsResponse(
        boolean requiresReconsent,
        String privacyContactEmail,
        boolean privacyContactConfigured,
        List<ConsentStatusDto> current,
        List<ConsentEventDto> history
    ) {}

    public record ConsentSubmissionDto(
        @NotBlank(message = "동의 항목 코드가 필요합니다.") String consentCode,
        @NotBlank(message = "정책 버전이 필요합니다.") String policyVersion,
        @NotBlank(message = "동의 유형이 필요합니다.") String action
    ) {}

    public record ConsentSubmitRequest(
        String source,
        List<ConsentSubmissionDto> consents
    ) {}
}

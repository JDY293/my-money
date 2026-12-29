package com.mymoney.policy;

import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.policy.PolicyDtos.ConsentEventDto;
import com.mymoney.policy.PolicyDtos.ConsentStatusDto;
import com.mymoney.policy.PolicyDtos.ConsentSubmissionDto;
import com.mymoney.policy.PolicyDtos.CurrentPoliciesResponse;
import com.mymoney.policy.PolicyDtos.PolicyDocumentDto;
import com.mymoney.policy.PolicyDtos.UserConsentsResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 중앙 정책 버전 관리 및 append-only 동의 이력 서비스.
 * - 기존 회원의 과거 동의를 소급 생성하지 않는다.
 * - 동의 이력은 수정/삭제 API를 제공하지 않고 이벤트로 누적한다.
 */
@Service
public class PolicyService {
    public static final String CODE_TERMS = "TERMS_OF_SERVICE";
    public static final String CODE_PRIVACY = "PRIVACY_POLICY_ACKNOWLEDGEMENT";
    public static final String CURRENT_VERSION = "1.0";
    public static final String EFFECTIVE_DATE = "2026-12-29";
    public static final int EMAIL_LOG_RETENTION_DAYS = 90;
    public static final int TRASH_RETENTION_DAYS = 30;
    public static final int VERIFICATION_TOKEN_RETENTION_DAYS = 30;
    public static final int REFRESH_TOKEN_RETENTION_DAYS = 30;

    private static final Set<String> VALID_CODES = Set.of(CODE_TERMS, CODE_PRIVACY);
    private static final Set<String> VALID_SOURCES = Set.of("SIGNUP", "SETTINGS", "RECONSENT");

    public static final List<PolicyDocumentDto> CURRENT_POLICIES = List.of(
        new PolicyDocumentDto(
            CODE_TERMS,
            "서비스 이용약관",
            CURRENT_VERSION,
            EFFECTIVE_DATE,
            true,
            "MY-MONEY 제한적 베타 서비스 이용 조건 및 책임 범위",
            "/terms"
        ),
        new PolicyDocumentDto(
            CODE_PRIVACY,
            "개인정보 처리방침",
            CURRENT_VERSION,
            EFFECTIVE_DATE,
            true,
            "회원 식별, 이메일 인증, 가계부 및 기기 연동 정보의 처리·보유·파기 기준",
            "/privacy"
        )
    );

    private final NamedParameterJdbcTemplate jdbc;
    private final DbValues dbValues;
    private final String privacyContactEmail;

    public PolicyService(
        NamedParameterJdbcTemplate jdbc,
        DbValues dbValues,
        @Value("${app.policy.privacy-contact-email:}") String privacyContactEmail
    ) {
        this.jdbc = jdbc;
        this.dbValues = dbValues;
        this.privacyContactEmail = privacyContactEmail == null ? "" : privacyContactEmail.trim();
    }

    public CurrentPoliciesResponse getCurrentPolicies() {
        boolean configured = !privacyContactEmail.isBlank();
        return new CurrentPoliciesResponse(
            "INDIVIDUAL",
            "정동윤",
            "본인 및 초대 사용자 대상 제한적 베타",
            configured ? privacyContactEmail : "",
            configured,
            EMAIL_LOG_RETENTION_DAYS,
            TRASH_RETENTION_DAYS,
            CURRENT_POLICIES
        );
    }

    public void validateSignupConsents(List<ConsentSubmissionDto> consents) {
        if (consents == null || consents.isEmpty()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "CONSENT_REQUIRED",
                "필수 서비스 이용약관 및 개인정보 처리방침에 동의해야 가입할 수 있습니다."
            );
        }
        Map<String, ConsentSubmissionDto> byCode = new HashMap<>();
        for (ConsentSubmissionDto item : consents) {
            if (item == null || item.consentCode() == null || !VALID_CODES.contains(item.consentCode().trim())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONSENT_CODE", "유효하지 않은 동의 항목입니다.");
            }
            String code = item.consentCode().trim();
            if (!CURRENT_VERSION.equals(item.policyVersion() == null ? "" : item.policyVersion().trim())) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_POLICY_VERSION",
                    "현재 유효한 정책 버전(" + CURRENT_VERSION + ")에 대해서만 동의할 수 있습니다."
                );
            }
            if (!"AGREED".equals(item.action() == null ? "" : item.action().trim())) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "CONSENT_REQUIRED",
                    "필수 약관 및 개인정보 처리방침 동의가 필요합니다."
                );
            }
            byCode.put(code, item);
        }
        if (!byCode.containsKey(CODE_TERMS) || !byCode.containsKey(CODE_PRIVACY)) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "CONSENT_REQUIRED",
                "서비스 이용약관(v" + CURRENT_VERSION + ") 및 개인정보 처리방침(v" + CURRENT_VERSION + ") 동의가 모두 필요합니다."
            );
        }
    }

    @Transactional
    public void recordConsents(UUID userId, String source, List<ConsentSubmissionDto> consents) {
        if (consents == null || consents.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CONSENT_REQUIRED", "동의 항목을 선택해 주세요.");
        }
        String normalizedSource = (source == null || source.isBlank()) ? "RECONSENT" : source.trim().toUpperCase();
        if (!VALID_SOURCES.contains(normalizedSource)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONSENT_SOURCE", "유효하지 않은 동의 경로입니다.");
        }

        // Per-user row lock serializes concurrent consent writes (Oracle / PostgreSQL / H2 compatible)
        List<Object> lockedUser = jdbc.queryForList(
            "SELECT id FROM users WHERE id = :uid FOR UPDATE",
            Map.of("uid", dbValues.idParam(userId)),
            Object.class
        );
        if (lockedUser.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "사용자를 찾을 수 없습니다.");
        }

        for (ConsentSubmissionDto item : consents) {
            if (item == null || item.consentCode() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONSENT_CODE", "유효하지 않은 동의 항목입니다.");
            }
            String code = item.consentCode().trim();
            String version = item.policyVersion() == null ? "" : item.policyVersion().trim();
            String action = item.action() == null ? "" : item.action().trim().toUpperCase();

            if (!VALID_CODES.contains(code)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONSENT_CODE", "유효하지 않은 동의 항목입니다.");
            }
            if (!CURRENT_VERSION.equals(version)) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_POLICY_VERSION",
                    "현재 유효한 정책 버전(" + CURRENT_VERSION + ")만 처리할 수 있습니다."
                );
            }
            if ("WITHDRAWN".equals(action)) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "WITHDRAWAL_REQUIRES_ACCOUNT_DELETE",
                    "필수 이용약관 철회는 회원 탈퇴를 통해 처리됩니다."
                );
            }
            if (!"AGREED".equals(action)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONSENT_ACTION", "유효하지 않은 동의 액션입니다.");
            }

            // Idempotent duplicate check under per-user lock: skip insert if latest event is already AGREED
            List<String> latest = jdbc.queryForList(
                """
                SELECT action FROM user_consents
                WHERE user_id = :uid AND consent_code = :code AND policy_version = :ver
                ORDER BY occurred_at DESC, created_at DESC
                """,
                new MapSqlParameterSource()
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("code", code)
                    .addValue("ver", version),
                String.class
            );
            if (!latest.isEmpty() && "AGREED".equals(latest.get(0))) {
                continue;
            }

            Instant now = Instant.now();
            jdbc.update(
                """
                INSERT INTO user_consents (id, user_id, consent_code, policy_version, action, source, occurred_at, created_at)
                VALUES (:id, :uid, :code, :ver, :action, :source, :occurredAt, :createdAt)
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(UUID.randomUUID()))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("code", code)
                    .addValue("ver", version)
                    .addValue("action", action)
                    .addValue("source", normalizedSource)
                    .addValue("occurredAt", Timestamp.from(now))
                    .addValue("createdAt", Timestamp.from(now))
            );
        }
    }

    public boolean hasCurrentRequiredConsents(UUID userId) {
        Map<String, String> latestAction = loadLatestActions(userId);
        return "AGREED".equals(latestAction.get(CODE_TERMS))
            && "AGREED".equals(latestAction.get(CODE_PRIVACY));
    }

    public UserConsentsResponse getUserConsents(UUID userId) {
        List<ConsentEventDto> history = jdbc.query(
            """
            SELECT id, consent_code, policy_version, action, source, occurred_at
            FROM user_consents
            WHERE user_id = :uid
            ORDER BY occurred_at DESC, created_at DESC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, rowNum) -> new ConsentEventDto(
                DbValues.getUuid(rs, "id"),
                rs.getString("consent_code"),
                rs.getString("policy_version"),
                rs.getString("action"),
                rs.getString("source"),
                DbValues.getInstant(rs, "occurred_at")
            )
        );

        Map<String, ConsentEventDto> latestCurrent = new HashMap<>();
        for (ConsentEventDto e : history) {
            if (CURRENT_VERSION.equals(e.policyVersion()) && !latestCurrent.containsKey(e.consentCode())) {
                latestCurrent.put(e.consentCode(), e);
            }
        }

        List<ConsentStatusDto> current = new ArrayList<>();
        boolean requiresReconsent = false;
        for (PolicyDocumentDto doc : CURRENT_POLICIES) {
            ConsentEventDto ev = latestCurrent.get(doc.code());
            boolean agreed = ev != null && "AGREED".equals(ev.action());
            if (doc.required() && !agreed) {
                requiresReconsent = true;
            }
            current.add(new ConsentStatusDto(
                doc.code(),
                doc.title(),
                doc.version(),
                doc.required(),
                agreed,
                agreed ? ev.occurredAt() : null,
                ev != null ? ev.source() : null,
                doc.summary(),
                doc.path()
            ));
        }

        boolean configured = !privacyContactEmail.isBlank();
        return new UserConsentsResponse(
            requiresReconsent,
            configured ? privacyContactEmail : "",
            configured,
            current,
            history
        );
    }

    private Map<String, String> loadLatestActions(UUID userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT consent_code, action FROM user_consents
            WHERE user_id = :uid AND policy_version = :ver
            ORDER BY occurred_at DESC, created_at DESC
            """,
            new MapSqlParameterSource()
                .addValue("uid", dbValues.idParam(userId))
                .addValue("ver", CURRENT_VERSION)
        );
        Map<String, String> map = new HashMap<>();
        for (Map<String, Object> r : rows) {
            String code = (String) r.get("consent_code");
            if (!map.containsKey(code)) {
                map.put(code, (String) r.get("action"));
            }
        }
        return map;
    }
}

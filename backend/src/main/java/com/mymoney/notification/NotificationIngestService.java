package com.mymoney.notification;

import com.mymoney.bank.BankCatalog;
import com.mymoney.bank.TransactionCategorizer;
import com.mymoney.classification.MerchantClassificationService;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.JwtService;
import com.mymoney.notification.NotificationIngestDtos.*;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Android 금융 알림(NotificationListenerService) 수신·저장 서비스.
 * - 원문 알림 텍스트는 수신하거나 저장/로깅하지 않는다.
 * - 클라이언트가 보낸 userId를 신뢰하지 않고, X-Device-Token 해시로 조회한 기기 소유자를 기준으로 저장한다.
 * - eventId 기반 중복 방지로 WorkManager 재전송 시 중복 거래 생성을 차단한다.
 * - 로그에 계좌번호, 금액, 거래처, 토큰 원문을 출력하지 않는다.
 */
@Service
public class NotificationIngestService {
    private static final long PAIRING_CODE_TTL_SECONDS = 600L; // 10 minutes
    private static final Set<String> VALID_TX_TYPES = Set.of("INCOME", "EXPENSE");
    private static final Set<String> VALID_TX_STATUSES = Set.of("NORMAL", "CANCELED", "CORRECTED");
    private static final String DEFAULT_PAYMENT_METHOD = "CASH";
    private static final String CUSTOM_PAYMENT_METHOD_PREFIX = "CUSTOM:";
    private static final int MAX_PAYMENT_METHOD_NAME_LENGTH = 40;
    private static final Map<String, String> BUILT_IN_PAYMENT_METHOD_LABELS = Map.of(
        "CASH", "현금",
        "TRANSFER", "계좌이체",
        "DEBIT_CARD", "체크카드",
        "CREDIT_CARD", "신용카드",
        "OTHER", "기타"
    );
    private static final Set<String> VALID_PAYMENT_METHODS = BUILT_IN_PAYMENT_METHOD_LABELS.keySet();
    private static final Set<String> RESERVED_PAYMENT_METHOD_NAMES = Set.of(
        "현금", "계좌이체", "체크카드", "신용카드", "기타",
        "cash", "transfer", "debit_card", "credit_card", "other"
    );
    private static final List<Map.Entry<String, String>> PAYMENT_METHOD_BANKS = List.of(
        Map.entry("KAKAOBANK", "카카오뱅크"),
        Map.entry("IBK", "IBK기업은행"),
        Map.entry("WOORI", "우리은행")
    );

    private final NamedParameterJdbcTemplate jdbc;
    private final DbValues dbValues;
    private final TransactionCategorizer categorizer;
    private final MerchantClassificationService classificationService;

    public NotificationIngestService(
        NamedParameterJdbcTemplate jdbc,
        DbValues dbValues,
        TransactionCategorizer categorizer,
        MerchantClassificationService classificationService
    ) {
        this.jdbc = jdbc;
        this.dbValues = dbValues;
        this.categorizer = categorizer;
        this.classificationService = classificationService;
    }

    @Transactional
    public PairingCodeIssueResponse issuePairingCode(UUID userId) {
        String rawCode = JwtService.generateOpaqueToken().substring(0, 12);
        Instant expiresAt = Instant.now().plusSeconds(PAIRING_CODE_TTL_SECONDS);
        jdbc.update(
            """
            INSERT INTO notification_pairing_codes (id, user_id, code_hash, status, expires_at)
            VALUES (:id, :uid, :hash, 'PENDING', :exp)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(UUID.randomUUID()))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("hash", JwtService.sha256Hex(rawCode))
                .addValue("exp", Timestamp.from(expiresAt))
        );
        return new PairingCodeIssueResponse(rawCode, expiresAt);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public DevicePairResponse pairDevice(DevicePairRequest req) {
        String codeHash = JwtService.sha256Hex(req.pairingCode().trim());
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, user_id, status, expires_at FROM notification_pairing_codes WHERE code_hash = :hash",
            Map.of("hash", codeHash)
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAIRING_CODE", "유효하지 않은 페어링 코드입니다.");
        }
        Map<String, Object> row = rows.get(0);
        UUID codeId = DbValues.toUuid(row.get("id"));
        UUID userId = DbValues.toUuid(row.get("user_id"));
        String status = (String) row.get("status");
        Instant expiresAt = DbValues.toInstant(row.get("expires_at"));
        Instant now = Instant.now();

        if (!"PENDING".equals(status)) {
            throw new ApiException(HttpStatus.CONFLICT, "PAIRING_CODE_USED", "이미 사용된 페어링 코드입니다.");
        }
        if (expiresAt == null || !expiresAt.isAfter(now)) {
            jdbc.update(
                "UPDATE notification_pairing_codes SET status = 'EXPIRED' WHERE id = :id AND status = 'PENDING'",
                Map.of("id", dbValues.idParam(codeId))
            );
            throw new ApiException(HttpStatus.BAD_REQUEST, "PAIRING_CODE_EXPIRED", "페어링 코드가 만료되었습니다.");
        }
        int claimed = jdbc.update(
            """
            UPDATE notification_pairing_codes
            SET status = 'CONSUMED', consumed_at = :now
            WHERE id = :id AND status = 'PENDING' AND expires_at > :now
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(codeId))
                .addValue("now", Timestamp.from(now))
        );
        if (claimed == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "PAIRING_CODE_USED", "이미 사용된 페어링 코드입니다.");
        }

        UUID deviceId = UUID.randomUUID();
        String rawDeviceToken = JwtService.generateOpaqueToken(); // 256-bit per-device token
        jdbc.update(
            """
            INSERT INTO notification_devices (id, user_id, device_name, platform, token_hash, status, last_seen_at)
            VALUES (:id, :uid, :name, 'ANDROID', :hash, 'ACTIVE', :now)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(deviceId))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("name", req.deviceName().trim())
                .addValue("hash", JwtService.sha256Hex(rawDeviceToken))
                .addValue("now", Timestamp.from(now))
        );
        return new DevicePairResponse(deviceId, req.deviceName().trim(), rawDeviceToken, now);
    }

    public List<DeviceSummaryDto> listDevices(UUID userId) {
        return jdbc.query(
            """
            SELECT id, device_name, platform, status, last_seen_at, revoked_at, created_at
            FROM notification_devices
            WHERE user_id = :uid
            ORDER BY created_at DESC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> new DeviceSummaryDto(
                DbValues.getUuid(rs, "id"),
                rs.getString("device_name"),
                rs.getString("platform"),
                rs.getString("status"),
                DbValues.getInstant(rs, "last_seen_at"),
                DbValues.getInstant(rs, "revoked_at"),
                DbValues.getInstant(rs, "created_at")
            )
        );
    }

    @Transactional
    public void revokeDevice(UUID userId, UUID deviceId) {
        int updated = jdbc.update(
            """
            UPDATE notification_devices
            SET status = 'REVOKED', revoked_at = :now
            WHERE id = :id AND user_id = :uid AND status = 'ACTIVE'
            """,
            new MapSqlParameterSource()
                .addValue("now", Timestamp.from(Instant.now()))
                .addValue("id", dbValues.idParam(deviceId))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "DEVICE_NOT_FOUND", "폐기할 활성 기기를 찾을 수 없습니다.");
        }
    }

    public IngestStatusDto getStatus(UUID userId) {
        List<DeviceSummaryDto> devices = listDevices(userId);
        int activeCount = (int) devices.stream().filter(d -> "ACTIVE".equals(d.status())).count();
        Instant lastSeen = devices.stream()
            .map(DeviceSummaryDto::lastSeenAt)
            .filter(t -> t != null)
            .max(Instant::compareTo)
            .orElse(null);
        Long txCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM transactions WHERE user_id = :uid AND source_type = 'ANDROID_NOTIFICATION' AND deleted_at IS NULL",
            Map.of("uid", dbValues.idParam(userId)),
            Long.class
        );
        return new IngestStatusDto(true, activeCount, txCount == null ? 0L : txCount, lastSeen);
    }

    public List<CustomPaymentMethodDto> listCustomPaymentMethods(UUID userId) {
        return jdbc.query(
            """
            SELECT id, code, name, created_at, updated_at
            FROM custom_payment_methods
            WHERE user_id = :uid
            ORDER BY created_at ASC, name ASC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> new CustomPaymentMethodDto(
                DbValues.getUuid(rs, "id"),
                rs.getString("code"),
                rs.getString("name"),
                DbValues.getInstant(rs, "created_at"),
                DbValues.getInstant(rs, "updated_at")
            )
        );
    }

    @Transactional
    public CustomPaymentMethodDto createCustomPaymentMethod(UUID userId, String rawName) {
        String name = validateCustomPaymentMethodName(rawName);
        String normalized = normalizePaymentMethodName(name);
        checkCustomPaymentMethodDuplicate(userId, normalized, null);

        UUID id = UUID.randomUUID();
        String code = CUSTOM_PAYMENT_METHOD_PREFIX + id;
        Instant now = Instant.now();
        try {
            jdbc.update(
                """
                INSERT INTO custom_payment_methods (id, user_id, code, name, normalized_name, created_at, updated_at)
                VALUES (:id, :uid, :code, :name, :norm, :now, :now)
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(id))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("code", code)
                    .addValue("name", name)
                    .addValue("norm", normalized)
                    .addValue("now", Timestamp.from(now))
            );
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_PAYMENT_METHOD", "이미 등록된 결제수단 이름입니다.");
        }
        return new CustomPaymentMethodDto(id, code, name, now, now);
    }

    @Transactional
    public CustomPaymentMethodDto updateCustomPaymentMethod(UUID userId, UUID id, String rawName) {
        List<Map<String, Object>> existingRows = jdbc.queryForList(
            """
            SELECT id, code, name, created_at
            FROM custom_payment_methods
            WHERE id = :id AND user_id = :uid
            """,
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId))
        );
        if (existingRows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CUSTOM_PAYMENT_METHOD_NOT_FOUND", "결제수단을 찾을 수 없습니다.");
        }
        Map<String, Object> existing = existingRows.get(0);
        String code = String.valueOf(existing.get("code"));
        Instant createdAt = DbValues.toInstant(existing.get("created_at"));

        String name = validateCustomPaymentMethodName(rawName);
        String normalized = normalizePaymentMethodName(name);
        checkCustomPaymentMethodDuplicate(userId, normalized, id);

        Instant now = Instant.now();
        try {
            // Rename updates only the master definition; historical transactions retain their snapshot name.
            jdbc.update(
                """
                UPDATE custom_payment_methods
                SET name = :name, normalized_name = :norm, updated_at = :now
                WHERE id = :id AND user_id = :uid
                """,
                new MapSqlParameterSource()
                    .addValue("name", name)
                    .addValue("norm", normalized)
                    .addValue("now", Timestamp.from(now))
                    .addValue("id", dbValues.idParam(id))
                    .addValue("uid", dbValues.idParam(userId))
            );
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_PAYMENT_METHOD", "이미 등록된 결제수단 이름입니다.");
        }
        return new CustomPaymentMethodDto(id, code, name, createdAt, now);
    }

    @Transactional
    public void deleteCustomPaymentMethod(UUID userId, UUID id) {
        List<String> codeRows = jdbc.queryForList(
            "SELECT code FROM custom_payment_methods WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId)),
            String.class
        );
        if (codeRows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CUSTOM_PAYMENT_METHOD_NOT_FOUND", "삭제할 결제수단을 찾을 수 없습니다.");
        }
        String code = codeRows.get(0);
        Instant now = Instant.now();

        // Reset any bank default pointing to the deleted custom payment method back to CASH.
        // Historical transactions keep their stored payment_method & payment_method_name snapshot.
        jdbc.update(
            """
            UPDATE bank_payment_methods
            SET payment_method = 'CASH', updated_at = :now
            WHERE user_id = :uid AND payment_method = :code
            """,
            new MapSqlParameterSource()
                .addValue("now", Timestamp.from(now))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("code", code)
        );
        jdbc.update(
            "DELETE FROM custom_payment_methods WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId))
        );
    }

    private String validateCustomPaymentMethodName(String rawName) {
        String trimmed = rawName == null ? "" : rawName.trim();
        if (trimmed.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAYMENT_METHOD_NAME", "결제수단 이름을 입력해 주세요.");
        }
        if (trimmed.length() > MAX_PAYMENT_METHOD_NAME_LENGTH) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "PAYMENT_METHOD_NAME_TOO_LONG",
                "결제수단 이름은 최대 " + MAX_PAYMENT_METHOD_NAME_LENGTH + "자까지 입력할 수 있습니다."
            );
        }
        if (RESERVED_PAYMENT_METHOD_NAMES.contains(normalizePaymentMethodName(trimmed))) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "DUPLICATE_PAYMENT_METHOD",
                "기본 제공 결제수단과 동일한 이름은 등록할 수 없습니다."
            );
        }
        return trimmed;
    }

    private String normalizePaymentMethodName(String name) {
        return name.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private void checkCustomPaymentMethodDuplicate(UUID userId, String normalizedName, UUID excludeId) {
        String sql = excludeId == null
            ? "SELECT COUNT(*) FROM custom_payment_methods WHERE user_id = :uid AND normalized_name = :norm"
            : "SELECT COUNT(*) FROM custom_payment_methods WHERE user_id = :uid AND normalized_name = :norm AND id <> :excludeId";
        MapSqlParameterSource params = new MapSqlParameterSource()
            .addValue("uid", dbValues.idParam(userId))
            .addValue("norm", normalizedName);
        if (excludeId != null) {
            params.addValue("excludeId", dbValues.idParam(excludeId));
        }
        Long count = jdbc.queryForObject(sql, params, Long.class);
        if (count != null && count > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_PAYMENT_METHOD", "이미 등록된 결제수단 이름입니다.");
        }
    }

    public List<BankPaymentMethodDto> listBankPaymentMethods(UUID userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT bank_code, payment_method, updated_at
            FROM bank_payment_methods
            WHERE user_id = :uid
            """,
            Map.of("uid", dbValues.idParam(userId))
        );
        Map<String, Map<String, Object>> byBank = new java.util.HashMap<>();
        for (Map<String, Object> row : rows) {
            String code = (String) row.get("bank_code");
            if (code != null) {
                byBank.put(code.toUpperCase(), row);
            }
        }
        Map<String, String> customNameByCode = new java.util.HashMap<>();
        for (CustomPaymentMethodDto custom : listCustomPaymentMethods(userId)) {
            customNameByCode.put(custom.code(), custom.name());
        }
        return PAYMENT_METHOD_BANKS.stream()
            .map(entry -> {
                String code = entry.getKey();
                Map<String, Object> row = byBank.get(code);
                String method = row == null ? DEFAULT_PAYMENT_METHOD : String.valueOf(row.get("payment_method"));
                String methodName = resolvePaymentMethodDisplayName(method, customNameByCode);
                if (methodName == null) {
                    method = DEFAULT_PAYMENT_METHOD;
                    methodName = BUILT_IN_PAYMENT_METHOD_LABELS.get(DEFAULT_PAYMENT_METHOD);
                }
                Instant updatedAt = row == null ? null : DbValues.toInstant(row.get("updated_at"));
                return new BankPaymentMethodDto(code, entry.getValue(), method, methodName, updatedAt);
            })
            .toList();
    }

    @Transactional
    public BankPaymentMethodDto updateBankPaymentMethod(UUID userId, String rawBankCode, String rawPaymentMethod) {
        String bankCode = rawBankCode == null ? "" : rawBankCode.trim().toUpperCase();
        String bankName = PAYMENT_METHOD_BANKS.stream()
            .filter(entry -> entry.getKey().equals(bankCode))
            .map(Map.Entry::getValue)
            .findFirst()
            .orElseThrow(() -> new ApiException(
                HttpStatus.BAD_REQUEST,
                "UNSUPPORTED_PAYMENT_METHOD_BANK",
                "결제수단 설정은 카카오뱅크, IBK기업은행, 우리은행만 지원합니다."
            ));
        String trimmedMethod = rawPaymentMethod == null ? "" : rawPaymentMethod.trim();
        String paymentMethod;
        String paymentMethodName;
        if (VALID_PAYMENT_METHODS.contains(trimmedMethod.toUpperCase())) {
            paymentMethod = trimmedMethod.toUpperCase();
            paymentMethodName = BUILT_IN_PAYMENT_METHOD_LABELS.get(paymentMethod);
        } else if (trimmedMethod.startsWith(CUSTOM_PAYMENT_METHOD_PREFIX)) {
            List<String> names = jdbc.queryForList(
                "SELECT name FROM custom_payment_methods WHERE user_id = :uid AND code = :code",
                Map.of("uid", dbValues.idParam(userId), "code", trimmedMethod),
                String.class
            );
            if (names.isEmpty()) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PAYMENT_METHOD",
                    "존재하지 않거나 삭제된 사용자 지정 결제수단입니다."
                );
            }
            paymentMethod = trimmedMethod;
            paymentMethodName = names.get(0);
        } else {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_PAYMENT_METHOD",
                "유효하지 않은 결제수단입니다."
            );
        }

        Instant now = Instant.now();
        int updated = jdbc.update(
            """
            UPDATE bank_payment_methods
            SET payment_method = :method, updated_at = :now
            WHERE user_id = :uid AND bank_code = :bankCode
            """,
            new MapSqlParameterSource()
                .addValue("method", paymentMethod)
                .addValue("now", Timestamp.from(now))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("bankCode", bankCode)
        );
        if (updated == 0) {
            try {
                jdbc.update(
                    """
                    INSERT INTO bank_payment_methods (id, user_id, bank_code, payment_method, created_at, updated_at)
                    VALUES (:id, :uid, :bankCode, :method, :now, :now)
                    """,
                    new MapSqlParameterSource()
                        .addValue("id", dbValues.idParam(UUID.randomUUID()))
                        .addValue("uid", dbValues.idParam(userId))
                        .addValue("bankCode", bankCode)
                        .addValue("method", paymentMethod)
                        .addValue("now", Timestamp.from(now))
                );
            } catch (DuplicateKeyException ex) {
                jdbc.update(
                    """
                    UPDATE bank_payment_methods
                    SET payment_method = :method, updated_at = :now
                    WHERE user_id = :uid AND bank_code = :bankCode
                    """,
                    new MapSqlParameterSource()
                        .addValue("method", paymentMethod)
                        .addValue("now", Timestamp.from(now))
                        .addValue("uid", dbValues.idParam(userId))
                        .addValue("bankCode", bankCode)
                );
            }
        }
        return new BankPaymentMethodDto(bankCode, bankName, paymentMethod, paymentMethodName, now);
    }

    private record ResolvedPaymentMethod(String code, String name) {}

    private String resolvePaymentMethodDisplayName(String code, Map<String, String> customNameByCode) {
        if (code == null || code.isBlank()) {
            return BUILT_IN_PAYMENT_METHOD_LABELS.get(DEFAULT_PAYMENT_METHOD);
        }
        String upper = code.toUpperCase();
        if (BUILT_IN_PAYMENT_METHOD_LABELS.containsKey(upper)) {
            return BUILT_IN_PAYMENT_METHOD_LABELS.get(upper);
        }
        return customNameByCode.get(code);
    }

    private ResolvedPaymentMethod resolveBankPaymentMethod(UUID userId, String bankCode) {
        List<String> rows = jdbc.queryForList(
            """
            SELECT payment_method
            FROM bank_payment_methods
            WHERE user_id = :uid AND bank_code = :bankCode
            """,
            Map.of("uid", dbValues.idParam(userId), "bankCode", bankCode),
            String.class
        );
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank()) {
            return new ResolvedPaymentMethod(DEFAULT_PAYMENT_METHOD, BUILT_IN_PAYMENT_METHOD_LABELS.get(DEFAULT_PAYMENT_METHOD));
        }
        String value = rows.get(0).trim();
        String upper = value.toUpperCase();
        if (VALID_PAYMENT_METHODS.contains(upper)) {
            return new ResolvedPaymentMethod(upper, BUILT_IN_PAYMENT_METHOD_LABELS.get(upper));
        }
        if (value.startsWith(CUSTOM_PAYMENT_METHOD_PREFIX)) {
            List<String> names = jdbc.queryForList(
                "SELECT name FROM custom_payment_methods WHERE user_id = :uid AND code = :code",
                Map.of("uid", dbValues.idParam(userId), "code", value),
                String.class
            );
            if (!names.isEmpty()) {
                return new ResolvedPaymentMethod(value, names.get(0));
            }
        }
        return new ResolvedPaymentMethod(DEFAULT_PAYMENT_METHOD, BUILT_IN_PAYMENT_METHOD_LABELS.get(DEFAULT_PAYMENT_METHOD));
    }

    public List<BankAccountLinkStatusDto> listBankAccountLinks(UUID userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT id, name, bank_code, masked_account_number, is_active
            FROM accounts
            WHERE user_id = :uid AND bank_code IS NOT NULL
            ORDER BY created_at ASC
            """,
            Map.of("uid", dbValues.idParam(userId))
        );
        Map<String, List<LinkedAccountSummaryDto>> byBank = new java.util.HashMap<>();
        for (Map<String, Object> row : rows) {
            String code = row.get("bank_code") == null ? null : String.valueOf(row.get("bank_code")).trim().toUpperCase();
            if (code == null || code.isEmpty()) continue;
            String masked = row.get("masked_account_number") == null ? null : String.valueOf(row.get("masked_account_number"));
            boolean active = row.get("is_active") instanceof Boolean b
                ? b
                : (row.get("is_active") instanceof Number n && n.intValue() != 0);
            String normalized = AccountNumberMatcher.normalize(masked);
            boolean matchReady = active && normalized != null && AccountNumberMatcher.countDigits(normalized) >= 4;
            byBank.computeIfAbsent(code, k -> new java.util.ArrayList<>())
                .add(new LinkedAccountSummaryDto(
                    DbValues.toUuid(row.get("id")),
                    String.valueOf(row.get("name")),
                    masked,
                    active,
                    matchReady
                ));
        }
        return PAYMENT_METHOD_BANKS.stream()
            .map(entry -> {
                List<LinkedAccountSummaryDto> list = byBank.getOrDefault(entry.getKey(), List.of());
                int matchReadyCount = (int) list.stream().filter(LinkedAccountSummaryDto::matchReady).count();
                return new BankAccountLinkStatusDto(
                    entry.getKey(),
                    entry.getValue(),
                    list.size(),
                    matchReadyCount,
                    list
                );
            })
            .toList();
    }

    private UUID resolveMatchedAccountId(
        UUID userId,
        String bankCode,
        String txType,
        Boolean transferDetected,
        String maskedAccountHint
    ) {
        boolean hasHint = maskedAccountHint != null && !maskedAccountHint.isBlank();
        if (!hasHint && !isSingleActiveAccountFallbackEligible(bankCode, txType, transferDetected)) {
            return null;
        }
        List<AccountNumberMatcher.CandidateAccount> candidates = jdbc.query(
            """
            SELECT id, bank_code, masked_account_number, is_active
            FROM accounts
            WHERE user_id = :uid AND bank_code = :bankCode
            """,
            Map.of("uid", dbValues.idParam(userId), "bankCode", bankCode),
            (rs, i) -> new AccountNumberMatcher.CandidateAccount(
                DbValues.getUuid(rs, "id"),
                rs.getString("bank_code"),
                rs.getString("masked_account_number"),
                DbValues.getBool(rs, "is_active")
            )
        );
        if (hasHint) {
            AccountNumberMatcher.MatchResult result = AccountNumberMatcher.findUniqueMatch(
                candidates, bankCode, maskedAccountHint
            );
            return result.status() == AccountNumberMatcher.MatchStatus.MATCHED
                ? result.matchedAccountId()
                : null;
        }
        UUID singleMatchReadyAccountId = null;
        int matchReadyCount = 0;
        for (AccountNumberMatcher.CandidateAccount acc : candidates) {
            if (!acc.isActive()) continue;
            if (acc.bankCode() == null || !bankCode.equals(acc.bankCode().trim().toUpperCase())) continue;
            String normalized = AccountNumberMatcher.normalize(acc.maskedAccountNumber());
            if (normalized == null || AccountNumberMatcher.countDigits(normalized) < 4) continue;
            matchReadyCount++;
            if (matchReadyCount > 1) {
                return null;
            }
            singleMatchReadyAccountId = acc.id();
        }
        return matchReadyCount == 1 ? singleMatchReadyAccountId : null;
    }

    private boolean isSingleActiveAccountFallbackEligible(String bankCode, String txType, Boolean transferDetected) {
        return "KAKAOBANK".equals(bankCode)
            && "EXPENSE".equals(txType)
            && Boolean.FALSE.equals(transferDetected);
    }

    @Transactional
    public IngestTransactionResponse ingestTransaction(String rawDeviceToken, IngestTransactionRequest req) {
        if (rawDeviceToken == null || rawDeviceToken.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "DEVICE_TOKEN_REQUIRED", "기기 인증 토큰이 필요합니다.");
        }
        String tokenHash = JwtService.sha256Hex(rawDeviceToken.trim());
        List<Map<String, Object>> devRows = jdbc.queryForList(
            "SELECT id, user_id, status FROM notification_devices WHERE token_hash = :hash",
            Map.of("hash", tokenHash)
        );
        if (devRows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_DEVICE_TOKEN", "유효하지 않은 기기 인증 토큰입니다.");
        }
        Map<String, Object> dev = devRows.get(0);
        if (!"ACTIVE".equals(dev.get("status"))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "DEVICE_REVOKED", "폐기된 기기 토큰입니다.");
        }
        UUID deviceId = DbValues.toUuid(dev.get("id"));
        UUID userId = DbValues.toUuid(dev.get("user_id"));

        // Update device heartbeat timestamp
        jdbc.update(
            "UPDATE notification_devices SET last_seen_at = :now WHERE id = :id",
            new MapSqlParameterSource()
                .addValue("now", Timestamp.from(Instant.now()))
                .addValue("id", dbValues.idParam(deviceId))
        );

        String bankCode = req.bankCode().trim().toUpperCase();
        boolean validBank = BankCatalog.ALL.stream().anyMatch(b -> b.code().equals(bankCode));
        if (!validBank) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_BANK", "지원하지 않는 은행 코드입니다.");
        }
        String txType = req.txType().trim().toUpperCase();
        if (!VALID_TX_TYPES.contains(txType)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TX_TYPE", "입금(INCOME) 또는 출금(EXPENSE)만 지원합니다.");
        }
        if (req.amount() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_AMOUNT", "거래 금액은 0보다 커야 합니다.");
        }
        String txStatus = (req.txStatus() == null || req.txStatus().isBlank())
            ? "NORMAL"
            : req.txStatus().trim().toUpperCase();
        if (!VALID_TX_STATUSES.contains(txStatus)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TX_STATUS", "거래 상태는 NORMAL, CANCELED, CORRECTED 중 하나여야 합니다.");
        }

        String eventId = req.eventId().trim();
        // Idempotent event-level deduplication (distinct from business transaction similarity)
        UUID existingId = findExistingNotificationTxId(userId, eventId);
        if (existingId != null) {
            return new IngestTransactionResponse("DUPLICATE", existingId, true, false, 0);
        }

        String counterparty = req.counterparty() == null ? "" : req.counterparty().trim();
        String memo = req.memo() == null ? "" : req.memo().trim();
        Boolean transferDetected = req.transferDetected();

        UUID categoryId;
        String categorySource;
        int categoryConfidence;
        boolean clsNeedsReview;
        String title;
        try {
            MerchantClassificationService.ClassificationDecision decision =
                classificationService.classifyAndResolve(userId, txType, counterparty, memo, bankCode, transferDetected);
            categoryId = decision.categoryId();
            categorySource = decision.categorySource();
            categoryConfidence = decision.confidence();
            clsNeedsReview = decision.needsReview();
            title = decision.title();
        } catch (Exception ex) {
            if (Boolean.TRUE.equals(transferDetected) || transferDetected == null) {
                categoryId = resolveCategoryId(userId, txType, "기타");
                categorySource = "AUTO";
                categoryConfidence = 30;
                clsNeedsReview = true;
                String fallbackLabel = Boolean.TRUE.equals(transferDetected) ? " 이체 거래" : " 알림 거래";
                title = counterparty.isEmpty() ? bankCode + fallbackLabel : counterparty;
            } else {
                TransactionCategorizer.Classification cls = categorizer.classify(txType, counterparty, memo);
                categoryId = resolveCategoryId(userId, txType, cls.categoryName());
                categorySource = "AUTO";
                categoryConfidence = cls.confidence();
                clsNeedsReview = cls.needsReview();
                title = counterparty.isEmpty() ? bankCode + " 알림 거래" : counterparty;
            }
        }

        UUID accountId = resolveMatchedAccountId(userId, bankCode, txType, transferDetected, req.maskedAccountNumber());
        String defaultPaymentMethod = DEFAULT_PAYMENT_METHOD;
        String defaultPaymentMethodName = BUILT_IN_PAYMENT_METHOD_LABELS.get(DEFAULT_PAYMENT_METHOD);
        UUID txId = UUID.randomUUID();

        try {
            jdbc.update(
                """
                INSERT INTO transactions (
                    id, user_id, tx_type, amount, tx_date, category_id, account_id,
                    title, memo, source_type, external_tx_id,
                    tx_status, category_source, category_confidence, counterparty_name,
                    payment_method, payment_method_name, transfer_detected
                ) VALUES (
                    :id, :uid, :txType, :amount, :txDate, :catId, :accId,
                    :title, :memo, 'ANDROID_NOTIFICATION', :extId,
                    :txStatus, :catSource, :confidence, :counterparty,
                    :paymentMethod, :paymentMethodName, :transferDetected
                )
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(txId))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("txType", txType)
                    .addValue("amount", req.amount())
                    .addValue("txDate", Date.valueOf(req.occurredDate()))
                    .addValue("catId", dbValues.idParam(categoryId))
                    .addValue("accId", dbValues.idParam(accountId))
                    .addValue("title", title)
                    .addValue("memo", memo)
                    .addValue("extId", eventId)
                    .addValue("txStatus", txStatus)
                    .addValue("catSource", categorySource)
                    .addValue("confidence", categoryConfidence)
                    .addValue("counterparty", counterparty.isEmpty() ? null : counterparty)
                    .addValue("paymentMethod", defaultPaymentMethod)
                    .addValue("paymentMethodName", defaultPaymentMethodName)
                    .addValue("transferDetected", req.transferDetected() == null ? null : dbValues.boolParam(req.transferDetected()))
            );
        } catch (DuplicateKeyException ex) {
            // Only treat as idempotent duplicate if the exact ANDROID_NOTIFICATION eventId already exists.
            // Any other UNIQUE violation is rethrown unchanged.
            UUID racedExistingId = findExistingNotificationTxId(userId, eventId);
            if (racedExistingId != null) {
                return new IngestTransactionResponse("DUPLICATE", racedExistingId, true, false, 0);
            }
            throw ex;
        }

        boolean needsReview = clsNeedsReview || !"NORMAL".equals(txStatus);
        return new IngestTransactionResponse("INGESTED", txId, false, needsReview, categoryConfidence);
    }

    private UUID findExistingNotificationTxId(UUID userId, String eventId) {
        List<String> existing = jdbc.queryForList(
            """
            SELECT id FROM transactions
            WHERE user_id = :uid AND source_type = 'ANDROID_NOTIFICATION' AND external_tx_id = :extId
            """,
            Map.of("uid", dbValues.idParam(userId), "extId", eventId),
            String.class
        );
        return existing.isEmpty() ? null : DbValues.toUuid(existing.get(0));
    }

    private UUID resolveCategoryId(UUID userId, String txType, String name) {
        List<String> exact = jdbc.queryForList(
            "SELECT id FROM categories WHERE user_id = :uid AND tx_type = :type AND name = :name",
            Map.of("uid", dbValues.idParam(userId), "type", txType, "name", name),
            String.class
        );
        if (!exact.isEmpty()) return DbValues.toUuid(exact.get(0));
        List<String> fallback = jdbc.queryForList(
            "SELECT id FROM categories WHERE user_id = :uid AND tx_type = :type AND name = '기타'",
            Map.of("uid", dbValues.idParam(userId), "type", txType),
            String.class
        );
        return fallback.isEmpty() ? null : DbValues.toUuid(fallback.get(0));
    }

    private UUID resolveDefaultAccountId(UUID userId) {
        List<String> rows = jdbc.queryForList(
            "SELECT id FROM accounts WHERE user_id = :uid ORDER BY created_at ASC",
            Map.of("uid", dbValues.idParam(userId)),
            String.class
        );
        return rows.isEmpty() ? null : DbValues.toUuid(rows.get(0));
    }
}

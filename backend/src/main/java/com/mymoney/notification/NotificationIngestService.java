package com.mymoney.notification;

import com.mymoney.bank.BankCatalog;
import com.mymoney.bank.TransactionCategorizer;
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

    private final NamedParameterJdbcTemplate jdbc;
    private final DbValues dbValues;
    private final TransactionCategorizer categorizer;

    public NotificationIngestService(
        NamedParameterJdbcTemplate jdbc,
        DbValues dbValues,
        TransactionCategorizer categorizer
    ) {
        this.jdbc = jdbc;
        this.dbValues = dbValues;
        this.categorizer = categorizer;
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
            "SELECT COUNT(*) FROM transactions WHERE user_id = :uid AND source_type = 'ANDROID_NOTIFICATION'",
            Map.of("uid", dbValues.idParam(userId)),
            Long.class
        );
        return new IngestStatusDto(true, activeCount, txCount == null ? 0L : txCount, lastSeen);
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
        TransactionCategorizer.Classification cls = categorizer.classify(txType, counterparty, memo);
        UUID categoryId = resolveCategoryId(userId, txType, cls.categoryName());
        UUID accountId = resolveDefaultAccountId(userId);
        UUID txId = UUID.randomUUID();
        String title = counterparty.isEmpty() ? bankCode + " 알림 거래" : counterparty;

        try {
            jdbc.update(
                """
                INSERT INTO transactions (
                    id, user_id, tx_type, amount, tx_date, category_id, account_id,
                    title, memo, source_type, external_tx_id,
                    tx_status, category_source, category_confidence, counterparty_name
                ) VALUES (
                    :id, :uid, :txType, :amount, :txDate, :catId, :accId,
                    :title, :memo, 'ANDROID_NOTIFICATION', :extId,
                    :txStatus, 'AUTO', :confidence, :counterparty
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
                    .addValue("confidence", cls.confidence())
                    .addValue("counterparty", counterparty.isEmpty() ? null : counterparty)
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

        boolean needsReview = cls.needsReview() || !"NORMAL".equals(txStatus);
        return new IngestTransactionResponse("INGESTED", txId, false, needsReview, cls.confidence());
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

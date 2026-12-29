package com.mymoney.policy;

import com.mymoney.common.DbValues;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인정보 보유기간 자동 파기 서비스 (idempotent, 배치 크기 제한, 민감정보 미출력).
 * - email_verification_send_logs: created_at 기준 90일 초과 기록 (user_id IS NULL 포함)
 * - transactions (휴지통): deleted_at IS NOT NULL AND deleted_at <= now - 30일 기록만 영구 삭제
 */
@Service
public class RetentionCleanupService {
    private static final Logger log = LoggerFactory.getLogger(RetentionCleanupService.class);
    private static final int DEFAULT_BATCH_SIZE = 500;

    private final NamedParameterJdbcTemplate jdbc;
    private final DbValues dbValues;

    public RetentionCleanupService(NamedParameterJdbcTemplate jdbc, DbValues dbValues) {
        this.jdbc = jdbc;
        this.dbValues = dbValues;
    }

    @Transactional
    public int purgeOldEmailSendLogs(Instant now) {
        return purgeOldEmailSendLogs(now, DEFAULT_BATCH_SIZE);
    }

    @Transactional
    public int purgeOldEmailSendLogs(Instant now, int batchSize) {
        Instant cutoff = now.minus(Duration.ofDays(PolicyService.EMAIL_LOG_RETENTION_DAYS));
        int safeBatch = Math.max(1, batchSize);
        int totalDeleted = 0;

        while (true) {
            List<Object> ids = jdbc.query(
                """
                SELECT id FROM email_verification_send_logs
                WHERE created_at < :cutoff
                ORDER BY created_at ASC
                FETCH FIRST :batch ROWS ONLY
                """,
                new MapSqlParameterSource()
                    .addValue("cutoff", Timestamp.from(cutoff))
                    .addValue("batch", safeBatch),
                (rs, rowNum) -> dbValues.idParam(DbValues.getUuid(rs, "id"))
            );
            if (ids.isEmpty()) {
                break;
            }
            int deleted = jdbc.update(
                "DELETE FROM email_verification_send_logs WHERE id IN (:ids) AND created_at < :cutoff",
                new MapSqlParameterSource()
                    .addValue("ids", ids)
                    .addValue("cutoff", Timestamp.from(cutoff))
            );
            totalDeleted += deleted;
            if (ids.size() < safeBatch) {
                break;
            }
        }
        log.info("Retention purge completed target=email_verification_send_logs deletedCount={}", totalDeleted);
        return totalDeleted;
    }

    @Transactional
    public int purgeExpiredTrashTransactions(Instant now) {
        return purgeExpiredTrashTransactions(now, DEFAULT_BATCH_SIZE);
    }

    @Transactional
    public int purgeExpiredTrashTransactions(Instant now, int batchSize) {
        Instant cutoff = now.minus(Duration.ofDays(PolicyService.TRASH_RETENTION_DAYS));
        int safeBatch = Math.max(1, batchSize);
        int totalDeleted = 0;

        while (true) {
            List<UUID> ids = jdbc.query(
                """
                SELECT id FROM transactions
                WHERE deleted_at IS NOT NULL AND deleted_at <= :cutoff
                ORDER BY deleted_at ASC
                FETCH FIRST :batch ROWS ONLY
                """,
                new MapSqlParameterSource()
                    .addValue("cutoff", Timestamp.from(cutoff))
                    .addValue("batch", safeBatch),
                (rs, rowNum) -> DbValues.getUuid(rs, "id")
            );
            if (ids.isEmpty()) {
                break;
            }
            List<Object> paramIds = ids.stream().map(dbValues::idParam).toList();
            // Detach any references from other transactions pointing to deleted original_tx_id (prevent dangling refs)
            jdbc.update(
                "UPDATE transactions SET original_tx_id = NULL WHERE original_tx_id IN (:ids)",
                Map.of("ids", paramIds)
            );
            // Only permanently delete soft-deleted rows past 30-day cutoff (NEVER touch active rows!)
            int deleted = jdbc.update(
                "DELETE FROM transactions WHERE id IN (:ids) AND deleted_at IS NOT NULL AND deleted_at <= :cutoff",
                new MapSqlParameterSource()
                    .addValue("ids", paramIds)
                    .addValue("cutoff", Timestamp.from(cutoff))
            );
            totalDeleted += deleted;
            if (ids.size() < safeBatch) {
                break;
            }
        }
        log.info("Retention purge completed target=trash_transactions deletedCount={}", totalDeleted);
        return totalDeleted;
    }

    /**
     * 만료 시점(expires_at)으로부터 30일 경과한 verification_tokens만 삭제한다.
     * EMAIL_VERIFY 및 PASSWORD_RESET 모두 동일 정책을 적용한다.
     */
    @Transactional
    public int purgeExpiredVerificationTokens(Instant now) {
        return purgeExpiredVerificationTokens(now, DEFAULT_BATCH_SIZE);
    }

    @Transactional
    public int purgeExpiredVerificationTokens(Instant now, int batchSize) {
        Instant cutoff = now.minus(Duration.ofDays(PolicyService.VERIFICATION_TOKEN_RETENTION_DAYS));
        int safeBatch = Math.max(1, batchSize);
        int totalDeleted = 0;

        while (true) {
            List<Object> ids = jdbc.query(
                """
                SELECT id FROM verification_tokens
                WHERE expires_at <= :cutoff
                ORDER BY expires_at ASC
                FETCH FIRST :batch ROWS ONLY
                """,
                new MapSqlParameterSource()
                    .addValue("cutoff", Timestamp.from(cutoff))
                    .addValue("batch", safeBatch),
                (rs, rowNum) -> dbValues.idParam(DbValues.getUuid(rs, "id"))
            );
            if (ids.isEmpty()) {
                break;
            }
            int deleted = jdbc.update(
                "DELETE FROM verification_tokens WHERE id IN (:ids) AND expires_at <= :cutoff",
                new MapSqlParameterSource()
                    .addValue("ids", ids)
                    .addValue("cutoff", Timestamp.from(cutoff))
            );
            totalDeleted += deleted;
            if (ids.size() < safeBatch) {
                break;
            }
        }
        log.info("Retention purge completed target=verification_tokens deletedCount={}", totalDeleted);
        return totalDeleted;
    }

    /**
     * Refresh Token 만료/폐기 후 30일 경과 건만 삭제한다.
     * - revoked_at IS NULL: expires_at <= cutoff
     * - revoked_at IS NOT NULL: max(expires_at, revoked_at) <= cutoff
     *   (즉 expires_at <= cutoff AND (revoked_at IS NULL OR revoked_at <= cutoff))
     */
    @Transactional
    public int purgeExpiredRefreshTokens(Instant now) {
        return purgeExpiredRefreshTokens(now, DEFAULT_BATCH_SIZE);
    }

    @Transactional
    public int purgeExpiredRefreshTokens(Instant now, int batchSize) {
        Instant cutoff = now.minus(Duration.ofDays(PolicyService.REFRESH_TOKEN_RETENTION_DAYS));
        int safeBatch = Math.max(1, batchSize);
        int totalDeleted = 0;

        while (true) {
            List<Object> ids = jdbc.query(
                """
                SELECT id FROM refresh_tokens
                WHERE expires_at <= :cutoff
                  AND (revoked_at IS NULL OR revoked_at <= :cutoff)
                ORDER BY expires_at ASC
                FETCH FIRST :batch ROWS ONLY
                """,
                new MapSqlParameterSource()
                    .addValue("cutoff", Timestamp.from(cutoff))
                    .addValue("batch", safeBatch),
                (rs, rowNum) -> dbValues.idParam(DbValues.getUuid(rs, "id"))
            );
            if (ids.isEmpty()) {
                break;
            }
            int deleted = jdbc.update(
                """
                DELETE FROM refresh_tokens
                WHERE id IN (:ids)
                  AND expires_at <= :cutoff
                  AND (revoked_at IS NULL OR revoked_at <= :cutoff)
                """,
                new MapSqlParameterSource()
                    .addValue("ids", ids)
                    .addValue("cutoff", Timestamp.from(cutoff))
            );
            totalDeleted += deleted;
            if (ids.size() < safeBatch) {
                break;
            }
        }
        log.info("Retention purge completed target=refresh_tokens deletedCount={}", totalDeleted);
        return totalDeleted;
    }
}

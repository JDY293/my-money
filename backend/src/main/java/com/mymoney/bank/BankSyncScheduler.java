package com.mymoney.bank;

import com.mymoney.common.DbValues;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 금융기관 API 이용 약관과 호출 제한을 준수하는 보수적 주기 동기화 스케줄러.
 * - app.bank.auto-sync.enabled=true 설정 시에만 활성화 (기본값 false).
 * - 사용자/연결 단위로 예외를 격리해 한 연결의 실패가 다른 사용자에 영향을 주지 않는다.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.bank.auto-sync.enabled", havingValue = "true")
public class BankSyncScheduler {
    private static final Logger log = LoggerFactory.getLogger(BankSyncScheduler.class);
    private final NamedParameterJdbcTemplate jdbc;
    private final BankSyncService syncService;
    private final DbValues dbValues;

    public BankSyncScheduler(NamedParameterJdbcTemplate jdbc, BankSyncService syncService, DbValues dbValues) {
        this.jdbc = jdbc;
        this.syncService = syncService;
        this.dbValues = dbValues;
    }

    // Default: every 6 hours (conservative against bank API rate limits)
    @Scheduled(fixedDelayString = "${app.bank.auto-sync.interval-ms:21600000}")
    public void runScheduledSync() {
        refreshExpiringConnections();
        List<Map<String, Object>> active = jdbc.queryForList(
            "SELECT id, user_id FROM bank_connections WHERE status = 'CONNECTED' AND auto_sync_enabled = :autoSyncEnabled",
            Map.of("autoSyncEnabled", dbValues.boolParam(true))
        );
        for (Map<String, Object> row : active) {
            UUID connId = DbValues.toUuid(row.get("id"));
            UUID userId = DbValues.toUuid(row.get("user_id"));
            try {
                syncService.runManualSync(userId, connId);
            } catch (Exception ex) {
                log.warn("Scheduled sync failed for connection {}: {}", connId, ex.getMessage());
            }
        }
    }

    /**
     * 만료 임박(기본 5분 전) 비-Mock CONNECTED 연결만 선별해 토큰을 사전 갱신한다.
     * - EXPIRED 연결은 제외해 불필요한 반복 호출을 방지한다.
     */
    public void refreshExpiringConnections() {
        Instant threshold = Instant.now().plusSeconds(syncService.getTokenRefreshBeforeSeconds());
        List<Map<String, Object>> expiring = jdbc.queryForList(
            """
            SELECT id, user_id FROM bank_connections
            WHERE status = 'CONNECTED' AND is_mock = :isMock
              AND token_expires_at IS NOT NULL AND token_expires_at <= :threshold
            """,
            new MapSqlParameterSource()
                .addValue("isMock", dbValues.boolParam(false))
                .addValue("threshold", Timestamp.from(threshold))
        );
        for (Map<String, Object> row : expiring) {
            UUID connId = DbValues.toUuid(row.get("id"));
            UUID userId = DbValues.toUuid(row.get("user_id"));
            try {
                syncService.ensureValidAccessToken(userId, connId);
            } catch (Exception ex) {
                log.warn("Scheduled token refresh failed for connection {}: {}", connId, ex.getMessage());
            }
        }
    }
}

package com.mymoney.bank;

import com.mymoney.common.DbValues;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
}

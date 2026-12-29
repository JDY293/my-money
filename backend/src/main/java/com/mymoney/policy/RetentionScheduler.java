package com.mymoney.policy;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 보유기간 자동 파기 스케줄러.
 * - 기본값은 비활성화(app.retention.enabled=false)이며 운영 승인 후 활성화한다.
 * - 배치 실패가 금융 API나 Backend 전체 동작에 영향을 주지 않도록 예외를 격리한다.
 */
@Component
@ConditionalOnProperty(name = "app.retention.enabled", havingValue = "true", matchIfMissing = false)
public class RetentionScheduler {
    private static final Logger log = LoggerFactory.getLogger(RetentionScheduler.class);
    private final RetentionCleanupService cleanupService;

    public RetentionScheduler(RetentionCleanupService cleanupService) {
        this.cleanupService = cleanupService;
    }

    @Scheduled(cron = "${app.retention.cron:0 30 3 * * *}", zone = "Asia/Seoul")
    public void runDailyRetentionPurge() {
        Instant now = Instant.now();
        try {
            cleanupService.purgeOldEmailSendLogs(now);
        } catch (Exception ex) {
            log.error("Retention purge failed target=email_verification_send_logs error={}", ex.getClass().getSimpleName());
        }
        try {
            cleanupService.purgeExpiredTrashTransactions(now);
        } catch (Exception ex) {
            log.error("Retention purge failed target=trash_transactions error={}", ex.getClass().getSimpleName());
        }
        try {
            cleanupService.purgeExpiredVerificationTokens(now);
        } catch (Exception ex) {
            log.error("Retention purge failed target=verification_tokens error={}", ex.getClass().getSimpleName());
        }
        try {
            cleanupService.purgeExpiredRefreshTokens(now);
        } catch (Exception ex) {
            log.error("Retention purge failed target=refresh_tokens error={}", ex.getClass().getSimpleName());
        }
    }
}

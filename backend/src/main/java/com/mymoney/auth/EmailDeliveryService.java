package com.mymoney.auth;

import com.mymoney.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

/**
 * 이메일 발송 어댑터.
 * SMTP/외부 발송 Provider가 설정되지 않은 경우 절대 발송 성공으로 허위 응답하지 않는다.
 */
@Service
public class EmailDeliveryService {
    private static final Logger log = LoggerFactory.getLogger(EmailDeliveryService.class);
    private final AppProperties properties;
    private final boolean isDevProfile;

    public EmailDeliveryService(AppProperties properties, Environment env) {
        this.properties = properties;
        this.isDevProfile = env.acceptsProfiles(Profiles.of("dev", "test"));
    }

    public record DeliveryResult(boolean sent, String status, String devOnlyToken) {}

    public DeliveryResult sendVerification(String email, String rawToken) {
        if (!properties.email().providerConfigured()) {
            if (isDevProfile) {
                log.info("[DEV] Verification token created for {} (no external SMTP configured)", email);
                return new DeliveryResult(false, "DEV_STUB_NOT_SENT", rawToken);
            }
            return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_CONFIGURED", null);
        }
        // Hook for real SMTP / SES / SendGrid implementation once credentials are configured
        return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_IMPLEMENTED", null);
    }

    public DeliveryResult sendPasswordReset(String email, String rawToken) {
        if (!properties.email().providerConfigured()) {
            if (isDevProfile) {
                log.info("[DEV] Password reset token created for {} (no external SMTP configured)", email);
                return new DeliveryResult(false, "DEV_STUB_NOT_SENT", rawToken);
            }
            return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_CONFIGURED", null);
        }
        return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_IMPLEMENTED", null);
    }
}

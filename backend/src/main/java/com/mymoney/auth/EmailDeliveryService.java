package com.mymoney.auth;

import com.mymoney.config.AppProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/**
 * 이메일 발송 어댑터 (Spring Boot Mail / SMTP).
 * - Gmail SMTP(STARTTLS 587 또는 SSL/TLS 465) 및 일반 SMTP 호환
 * - SMTP 미설정 시 발송 성공으로 허위 응답하지 않는다.
 * - 로그에는 토큰 원문, 비밀번호, 인증 링크 전체를 절대 출력하지 않는다.
 */
@Service
public class EmailDeliveryService {
    private static final Logger log = LoggerFactory.getLogger(EmailDeliveryService.class);

    private final AppProperties properties;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final Environment env;
    private final boolean isDevProfile;

    public EmailDeliveryService(
        AppProperties properties,
        ObjectProvider<JavaMailSender> mailSenderProvider,
        Environment env
    ) {
        this.properties = properties;
        this.mailSenderProvider = mailSenderProvider;
        this.env = env;
        this.isDevProfile = env.acceptsProfiles(Profiles.of("dev", "test"));
    }

    public record DeliveryResult(boolean sent, String status, String devOnlyToken) {}

    public boolean isSmtpReady() {
        if (!properties.email().providerConfigured()) {
            return false;
        }
        String host = env.getProperty("spring.mail.host", "");
        String username = env.getProperty("spring.mail.username", "");
        String password = env.getProperty("spring.mail.password", "");
        String from = resolveFromAddress(username);
        if (host.isBlank() || username.isBlank() || password.isBlank() || from.isBlank()) {
            return false;
        }
        return mailSenderProvider.getIfAvailable() != null;
    }

    public DeliveryResult sendVerification(String email, String rawToken) {
        if (!properties.email().providerConfigured()) {
            if (isDevProfile) {
                log.info("[DEV] Verification token created for {} (SMTP not configured)", maskEmail(email));
                return new DeliveryResult(false, "DEV_STUB_NOT_SENT", rawToken);
            }
            return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_CONFIGURED", null);
        }

        if (!isSmtpReady()) {
            log.warn("Email verification requested for {} but SMTP configuration is incomplete", maskEmail(email));
            return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_CONFIGURED", null);
        }

        String encodedToken = URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
        String verifyUrl = properties.effectivePublicUrl() + "/verify-email?token=" + encodedToken;
        String subject = "[MY-MONEY] 이메일 인증을 완료해 주세요";
        String plainBody = """
            안녕하세요, MY-MONEY입니다.

            아래 링크를 클릭하여 이메일 인증을 완료해 주세요. (유효기간: 24시간)
            %s

            본인이 요청하지 않았다면 이 메일을 무시하셔도 됩니다.
            """.formatted(verifyUrl);
        String htmlBody = """
            <div style="font-family: Arial, 'Apple SD Gothic Neo', sans-serif; max-width: 520px; margin: 0 auto; padding: 24px; color: #1f2937;">
              <h2 style="color: #0F8A5F; margin: 0 0 12px;">MY-MONEY 이메일 인증</h2>
              <p style="font-size: 14px; line-height: 1.6; margin: 0 0 20px;">
                안녕하세요, MY-MONEY 회원가입을 환영합니다.<br/>
                아래 버튼을 클릭하여 이메일 인증을 완료해 주세요. (유효기간: <strong>24시간</strong>)
              </p>
              <a href="%s" style="display: inline-block; background-color: #0F8A5F; color: #ffffff; text-decoration: none; padding: 12px 24px; border-radius: 8px; font-weight: bold; font-size: 14px;">
                이메일 인증하기
              </a>
              <p style="font-size: 12px; color: #6b7280; margin: 24px 0 0; line-height: 1.5;">
                버튼이 동작하지 않으면 브라우저에 아래 주소를 붙여넣어 주세요.<br/>
                <span style="word-break: break-all;">%s</span>
              </p>
              <p style="font-size: 12px; color: #9ca3af; margin: 16px 0 0;">
                본인이 요청하지 않았다면 이 메일을 무시하셔도 됩니다.
              </p>
            </div>
            """.formatted(escapeHtml(verifyUrl), escapeHtml(verifyUrl));

        return sendMail(email, subject, plainBody, htmlBody, "EMAIL_VERIFY");
    }

    public DeliveryResult sendPasswordReset(String email, String rawToken) {
        if (!properties.email().providerConfigured()) {
            if (isDevProfile) {
                log.info("[DEV] Password reset token created for {} (SMTP not configured)", maskEmail(email));
                return new DeliveryResult(false, "DEV_STUB_NOT_SENT", rawToken);
            }
            return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_CONFIGURED", null);
        }

        if (!isSmtpReady()) {
            log.warn("Password reset requested for {} but SMTP configuration is incomplete", maskEmail(email));
            return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_CONFIGURED", null);
        }

        String encodedToken = URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
        String resetUrl = properties.effectivePublicUrl() + "/reset-password?token=" + encodedToken;
        String subject = "[MY-MONEY] 비밀번호 재설정 안내";
        String plainBody = """
            안녕하세요, MY-MONEY입니다.

            아래 링크를 클릭하여 비밀번호를 재설정해 주세요. (유효기간: 30분)
            %s

            본인이 요청하지 않았다면 이 메일을 무시하셔도 됩니다.
            """.formatted(resetUrl);
        String htmlBody = """
            <div style="font-family: Arial, 'Apple SD Gothic Neo', sans-serif; max-width: 520px; margin: 0 auto; padding: 24px; color: #1f2937;">
              <h2 style="color: #0F8A5F; margin: 0 0 12px;">MY-MONEY 비밀번호 재설정</h2>
              <p style="font-size: 14px; line-height: 1.6; margin: 0 0 20px;">
                아래 버튼을 클릭하여 비밀번호를 재설정해 주세요. (유효기간: <strong>30분</strong>)
              </p>
              <a href="%s" style="display: inline-block; background-color: #0F8A5F; color: #ffffff; text-decoration: none; padding: 12px 24px; border-radius: 8px; font-weight: bold; font-size: 14px;">
                비밀번호 재설정하기
              </a>
              <p style="font-size: 12px; color: #9ca3af; margin: 16px 0 0;">
                본인이 요청하지 않았다면 이 메일을 무시하셔도 됩니다.
              </p>
            </div>
            """.formatted(escapeHtml(resetUrl));

        return sendMail(email, subject, plainBody, htmlBody, "PASSWORD_RESET");
    }

    private DeliveryResult sendMail(String toEmail, String subject, String plainBody, String htmlBody, String type) {
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            return new DeliveryResult(false, "EMAIL_PROVIDER_NOT_CONFIGURED", null);
        }
        String username = env.getProperty("spring.mail.username", "");
        String from = resolveFromAddress(username);
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(plainBody, htmlBody);
            sender.send(message);
            log.info("Email sent type={} to={}", type, maskEmail(toEmail));
            return new DeliveryResult(true, "SENT", null);
        } catch (MailException | MessagingException ex) {
            log.error("Email send failed type={} to={} error={}", type, maskEmail(toEmail), ex.getClass().getSimpleName());
            return new DeliveryResult(false, "EMAIL_SEND_FAILED", null);
        }
    }

    private String resolveFromAddress(String fallbackUsername) {
        String configuredFrom = properties.email().from();
        if (configuredFrom != null && !configuredFrom.isBlank()) {
            return configuredFrom.trim();
        }
        return fallbackUsername == null ? "" : fallbackUsername.trim();
    }

    private static String maskEmail(String email) {
        if (email == null || email.isBlank()) return "***";
        int at = email.indexOf('@');
        if (at <= 1) return "***" + (at >= 0 ? email.substring(at) : "");
        return email.charAt(0) + "***" + email.substring(at);
    }

    private static String escapeHtml(String value) {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;");
    }
}

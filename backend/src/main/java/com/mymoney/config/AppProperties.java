package com.mymoney.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
    String publicUrl,
    Jwt jwt,
    Cookie cookie,
    Cors cors,
    Email email,
    Bank bank
) {
    public record Jwt(String secret, long accessExpirationSeconds, long refreshExpirationSeconds) {}
    public record Cookie(boolean secure, String sameSite) {}
    public record Cors(List<String> allowedOrigins) {}
    public record Email(
        boolean providerConfigured,
        String from,
        Integer resendCooldownSeconds,
        Integer resendEmailMaxPerHour,
        Integer resendIpMaxPerHour
    ) {
        public int effectiveCooldownSeconds() {
            return resendCooldownSeconds != null && resendCooldownSeconds > 0 ? resendCooldownSeconds : 60;
        }
        public int effectiveEmailMaxPerHour() {
            return resendEmailMaxPerHour != null && resendEmailMaxPerHour > 0 ? resendEmailMaxPerHour : 5;
        }
        public int effectiveIpMaxPerHour() {
            return resendIpMaxPerHour != null && resendIpMaxPerHour > 0 ? resendIpMaxPerHour : 20;
        }
    }
    public record Bank(boolean mockEnabled) {}

    public String effectivePublicUrl() {
        String raw = (publicUrl == null || publicUrl.isBlank()) ? "https://jdy293.github.io/my-money" : publicUrl.trim();
        while (raw.endsWith("/")) {
            raw = raw.substring(0, raw.length() - 1);
        }
        return raw;
    }
}

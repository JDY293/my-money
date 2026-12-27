package com.mymoney.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
    Jwt jwt,
    Cookie cookie,
    Cors cors,
    Email email,
    Bank bank
) {
    public record Jwt(String secret, long accessExpirationSeconds, long refreshExpirationSeconds) {}
    public record Cookie(boolean secure, String sameSite) {}
    public record Cors(List<String> allowedOrigins) {}
    public record Email(boolean providerConfigured) {}
    public record Bank(boolean mockEnabled) {}
}

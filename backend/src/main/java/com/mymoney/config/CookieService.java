package com.mymoney.config;

import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

@Service
public class CookieService {
    public static final String REFRESH_COOKIE = "mm_refresh_token";
    public static final String CSRF_COOKIE = "XSRF-TOKEN";
    private final AppProperties properties;

    public CookieService(AppProperties properties) {
        this.properties = properties;
    }

    public void writeRefreshCookie(HttpServletResponse response, String rawRefreshToken) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, rawRefreshToken)
            .httpOnly(true)
            .secure(properties.cookie().secure())
            .sameSite(properties.cookie().sameSite())
            .path("/api/auth")
            .maxAge(Duration.ofSeconds(properties.jwt().refreshExpirationSeconds()))
            .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, "")
            .httpOnly(true)
            .secure(properties.cookie().secure())
            .sameSite(properties.cookie().sameSite())
            .path("/api/auth")
            .maxAge(0)
            .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}

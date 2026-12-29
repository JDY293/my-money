package com.mymoney.auth;

import com.mymoney.auth.AuthDtos.AuthTokenResponse;
import com.mymoney.auth.AuthDtos.ForgotPasswordRequest;
import com.mymoney.auth.AuthDtos.LoginRequest;
import com.mymoney.auth.AuthDtos.MessageResponse;
import com.mymoney.auth.AuthDtos.ResendVerificationRequest;
import com.mymoney.auth.AuthDtos.ResendVerificationResponse;
import com.mymoney.auth.AuthDtos.ResetPasswordRequest;
import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthDtos.SignupResponse;
import com.mymoney.auth.AuthDtos.VerifyEmailRequest;
import com.mymoney.config.CookieService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;
    private final CookieService cookieService;

    public AuthController(AuthService authService, CookieService cookieService) {
        this.authService = authService;
        this.cookieService = cookieService;
    }

    @PostMapping("/signup")
    public ResponseEntity<SignupResponse> signup(@Valid @RequestBody SignupRequest req, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.signupWithConsents(req, extractClientIp(request)));
    }

    @PostMapping("/verify-email")
    public MessageResponse verifyEmail(@Valid @RequestBody VerifyEmailRequest req) {
        return authService.verifyEmail(req.token());
    }

    @PostMapping("/resend-verification")
    public ResendVerificationResponse resendVerification(
        @Valid @RequestBody ResendVerificationRequest req,
        HttpServletRequest request
    ) {
        return authService.resendVerification(req.email(), extractClientIp(request));
    }

    @PostMapping("/login")
    public AuthTokenResponse login(@Valid @RequestBody LoginRequest req, HttpServletResponse response) {
        var bundle = authService.login(req);
        cookieService.writeRefreshCookie(response, bundle.rawRefreshToken());
        return bundle.response();
    }

    @PostMapping("/refresh")
    public AuthTokenResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        String raw = extractCookie(request, CookieService.REFRESH_COOKIE);
        var bundle = authService.refresh(raw);
        cookieService.writeRefreshCookie(response, bundle.rawRefreshToken());
        return bundle.response();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        authService.logout(extractCookie(request, CookieService.REFRESH_COOKIE));
        cookieService.clearRefreshCookie(response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/forgot-password")
    public MessageResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest req) {
        return authService.forgotPassword(req);
    }

    @PostMapping("/reset-password")
    public MessageResponse resetPassword(@Valid @RequestBody ResetPasswordRequest req, HttpServletResponse response) {
        cookieService.clearRefreshCookie(response);
        return authService.resetPassword(req);
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }

    private String extractCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) {
            if (name.equals(c.getName())) return c.getValue();
        }
        return null;
    }
}

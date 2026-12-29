package com.mymoney.auth;

import com.mymoney.policy.PolicyDtos.ConsentSubmissionDto;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {}

    public record SignupRequest(
        @NotBlank(message = "이름을 입력해 주세요.") @Size(min = 2, max = 100) String displayName,
        @NotBlank(message = "이메일을 입력해 주세요.") @Email(message = "올바른 이메일 형식이 아닙니다.") String email,
        @NotBlank(message = "비밀번호를 입력해 주세요.") @Size(min = 8, max = 100, message = "비밀번호는 8자 이상이어야 합니다.") String password,
        List<ConsentSubmissionDto> consents
    ) {
        public SignupRequest(String displayName, String email, String password) {
            this(displayName, email, password, null);
        }
    }

    public record SignupResponse(
        UUID userId,
        String email,
        boolean emailSent,
        String emailStatus,
        String message,
        String devVerificationToken
    ) {}

    public record VerifyEmailRequest(@NotBlank String token) {}

    public record ResendVerificationRequest(
        @NotBlank(message = "이메일을 입력해 주세요.") @Email(message = "올바른 이메일 형식이 아닙니다.") String email
    ) {}

    public record ResendVerificationResponse(
        boolean emailSent,
        String status,
        String message,
        long retryAfterSeconds
    ) {}

    public record LoginRequest(
        @NotBlank @Email String email,
        @NotBlank String password,
        String deviceLabel
    ) {}

    public record AuthTokenResponse(
        String accessToken,
        long expiresInSeconds,
        UserProfileResponse user
    ) {}

    public record ForgotPasswordRequest(@NotBlank @Email String email) {}

    public record ResetPasswordRequest(
        @NotBlank String token,
        @NotBlank @Size(min = 8, max = 100, message = "새 비밀번호는 8자 이상이어야 합니다.") String newPassword
    ) {}

    public record UpdateUserRequest(
        @NotBlank @Size(min = 2, max = 100) String displayName
    ) {}

    public record DeleteUserRequest(
        @NotBlank(message = "비밀번호를 입력해 주세요.") String password
    ) {}

    public record UserProfileResponse(
        UUID id,
        String email,
        String displayName,
        boolean emailVerified,
        String currency,
        String theme,
        Instant createdAt,
        boolean isMockSession
    ) {}

    public record MessageResponse(String message, String status) {}
}

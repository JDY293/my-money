package com.mymoney.auth;

import com.mymoney.auth.AuthDtos.AuthTokenResponse;
import com.mymoney.auth.AuthDtos.ForgotPasswordRequest;
import com.mymoney.auth.AuthDtos.LoginRequest;
import com.mymoney.auth.AuthDtos.MessageResponse;
import com.mymoney.auth.AuthDtos.ResetPasswordRequest;
import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthDtos.SignupResponse;
import com.mymoney.auth.AuthDtos.UserProfileResponse;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.AppProperties;
import com.mymoney.config.JwtService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private static final long VERIFY_TOKEN_TTL_SECONDS = 86_400; // 24h
    private static final long RESET_TOKEN_TTL_SECONDS = 1_800;   // 30m

    private final NamedParameterJdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AppProperties properties;
    private final EmailDeliveryService emailDelivery;
    private final DbValues dbValues;

    public AuthService(
        NamedParameterJdbcTemplate jdbc,
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        AppProperties properties,
        EmailDeliveryService emailDelivery,
        DbValues dbValues
    ) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.properties = properties;
        this.emailDelivery = emailDelivery;
        this.dbValues = dbValues;
    }

    public record LoginBundle(AuthTokenResponse response, String rawRefreshToken) {}

    @Transactional
    public SignupResponse signup(SignupRequest req) {
        String email = req.email().trim().toLowerCase();
        Integer exists = jdbc.queryForObject(
            "SELECT COUNT(*) FROM users WHERE email = :email",
            Map.of("email", email),
            Integer.class
        );
        if (exists != null && exists > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "이미 가입된 이메일입니다.");
        }

        UUID userId = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO users (id, email, password_hash, display_name, email_verified, role, status)
            VALUES (:id, :email, :pw, :name, :emailVerified, 'USER', 'ACTIVE')
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(userId))
                .addValue("email", email)
                .addValue("pw", passwordEncoder.encode(req.password()))
                .addValue("name", req.displayName().trim())
                .addValue("emailVerified", dbValues.boolParam(false))
        );

        jdbc.update(
            "INSERT INTO user_settings (user_id, currency, theme) VALUES (:uid, 'KRW', 'light')",
            Map.of("uid", dbValues.idParam(userId))
        );

        seedDefaultsForUser(userId);

        String rawVerifyToken = createVerificationToken(userId, "EMAIL_VERIFY", VERIFY_TOKEN_TTL_SECONDS);
        var delivery = emailDelivery.sendVerification(email, rawVerifyToken);
        String msg = delivery.sent()
            ? "인증 이메일이 발송되었습니다."
            : "회원가입이 완료되었으나 이메일 발송 서버가 설정되지 않아 인증 메일은 발송되지 않았습니다.";

        return new SignupResponse(userId, email, delivery.sent(), delivery.status(), msg, delivery.devOnlyToken());
    }

    @Transactional
    public MessageResponse verifyEmail(String rawToken) {
        UUID userId = consumeVerificationToken(rawToken, "EMAIL_VERIFY");
        jdbc.update(
            "UPDATE users SET email_verified = :emailVerified, updated_at = CURRENT_TIMESTAMP WHERE id = :id",
            Map.of("id", dbValues.idParam(userId), "emailVerified", dbValues.boolParam(true))
        );
        return new MessageResponse("이메일 인증이 완료되었습니다.", "VERIFIED");
    }

    @Transactional
    public LoginBundle login(LoginRequest req) {
        String email = req.email().trim().toLowerCase();
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, email, password_hash, display_name, email_verified, role, status, created_at FROM users WHERE email = :email",
            Map.of("email", email)
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다.");
        }
        Map<String, Object> u = rows.get(0);
        if (!passwordEncoder.matches(req.password(), (String) u.get("password_hash"))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다.");
        }
        if (!"ACTIVE".equals(u.get("status"))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "비활성화된 계정입니다.");
        }

        UUID userId = DbValues.toUuid(u.get("id"));
        String role = (String) u.get("role");
        String accessToken = jwtService.createAccessToken(userId, email, role);
        String rawRefresh = issueRefreshToken(userId, UUID.randomUUID(), req.deviceLabel());
        UserProfileResponse profile = getUserProfile(userId);
        return new LoginBundle(new AuthTokenResponse(accessToken, jwtService.getAccessExpirationSeconds(), profile), rawRefresh);
    }

    /**
     * Refresh Token 회전 및 재사용 탐지.
     * 이미 폐기된(revoked) 토큰이 다시 제시되면 동일 family_id 전체를 즉시 폐기한다.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public LoginBundle refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "MISSING_REFRESH_TOKEN", "인증이 만료되었습니다. 다시 로그인해 주세요.");
        }
        String hash = JwtService.sha256Hex(rawRefreshToken);
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, user_id, family_id, device_label, expires_at, revoked_at FROM refresh_tokens WHERE token_hash = :hash",
            Map.of("hash", hash)
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "유효하지 않은 인증 토큰입니다.");
        }
        Map<String, Object> row = rows.get(0);
        UUID tokenId = DbValues.toUuid(row.get("id"));
        UUID userId = DbValues.toUuid(row.get("user_id"));
        UUID familyId = DbValues.toUuid(row.get("family_id"));
        Instant expiresAt = DbValues.toInstant(row.get("expires_at"));
        Object revokedAt = row.get("revoked_at");

        if (revokedAt != null) {
            // Reuse detected -> revoke whole token family!
            jdbc.update(
                "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP WHERE family_id = :fid AND revoked_at IS NULL",
                Map.of("fid", dbValues.idParam(familyId))
            );
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED", "보안 위협이 감지되어 모든 세션이 종료되었습니다.");
        }
        if (expiresAt.isBefore(Instant.now())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_EXPIRED", "세션이 만료되었습니다. 다시 로그인해 주세요.");
        }

        String newRawRefresh = issueRefreshToken(userId, familyId, (String) row.get("device_label"));
        UUID newId = DbValues.toUuid(jdbc.queryForObject(
            "SELECT id FROM refresh_tokens WHERE token_hash = :hash",
            Map.of("hash", JwtService.sha256Hex(newRawRefresh)),
            String.class
        ));
        jdbc.update(
            "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP, replaced_by = :nextId WHERE id = :id",
            new MapSqlParameterSource().addValue("nextId", dbValues.idParam(newId)).addValue("id", dbValues.idParam(tokenId))
        );

        UserProfileResponse profile = getUserProfile(userId);
        String accessToken = jwtService.createAccessToken(userId, profile.email(), "USER");
        return new LoginBundle(new AuthTokenResponse(accessToken, jwtService.getAccessExpirationSeconds(), profile), newRawRefresh);
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) return;
        jdbc.update(
            "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP WHERE token_hash = :hash AND revoked_at IS NULL",
            Map.of("hash", JwtService.sha256Hex(rawRefreshToken))
        );
    }

    @Transactional
    public MessageResponse forgotPassword(ForgotPasswordRequest req) {
        String email = req.email().trim().toLowerCase();
        List<String> ids = jdbc.queryForList("SELECT id FROM users WHERE email = :email", Map.of("email", email), String.class);
        String status = "PROCESSED";
        if (!ids.isEmpty()) {
            String rawToken = createVerificationToken(DbValues.toUuid(ids.get(0)), "PASSWORD_RESET", RESET_TOKEN_TTL_SECONDS);
            var delivery = emailDelivery.sendPasswordReset(email, rawToken);
            status = delivery.status();
        }
        return new MessageResponse(
            properties.email().providerConfigured()
                ? "가입된 이메일인 경우 비밀번호 재설정 안내가 발송됩니다."
                : "요청이 접수되었으나 현재 이메일 발송 서버가 설정되지 않았습니다.",
            status
        );
    }

    @Transactional
    public MessageResponse resetPassword(ResetPasswordRequest req) {
        UUID userId = consumeVerificationToken(req.token(), "PASSWORD_RESET");
        jdbc.update(
            "UPDATE users SET password_hash = :pw, updated_at = CURRENT_TIMESTAMP WHERE id = :id",
            new MapSqlParameterSource()
                .addValue("pw", passwordEncoder.encode(req.newPassword()))
                .addValue("id", dbValues.idParam(userId))
        );
        jdbc.update(
            "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = :uid AND revoked_at IS NULL",
            Map.of("uid", dbValues.idParam(userId))
        );
        return new MessageResponse("비밀번호가 변경되었습니다. 다시 로그인해 주세요.", "PASSWORD_RESET");
    }

    public UserProfileResponse getUserProfile(UUID userId) {
        List<UserProfileResponse> list = jdbc.query(
            """
            SELECT u.id, u.email, u.display_name, u.email_verified, u.created_at,
                   COALESCE(s.currency, 'KRW') AS currency, COALESCE(s.theme, 'light') AS theme
            FROM users u
            LEFT JOIN user_settings s ON s.user_id = u.id
            WHERE u.id = :id
            """,
            Map.of("id", dbValues.idParam(userId)),
            (rs, rowNum) -> new UserProfileResponse(
                DbValues.getUuid(rs, "id"),
                rs.getString("email"),
                rs.getString("display_name"),
                DbValues.getBool(rs, "email_verified"),
                rs.getString("currency"),
                rs.getString("theme"),
                DbValues.getInstant(rs, "created_at"),
                false
            )
        );
        if (list.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "사용자를 찾을 수 없습니다.");
        }
        return list.get(0);
    }

    @Transactional
    public UserProfileResponse updateProfile(UUID userId, String displayName) {
        jdbc.update(
            "UPDATE users SET display_name = :name, updated_at = CURRENT_TIMESTAMP WHERE id = :id",
            new MapSqlParameterSource().addValue("name", displayName.trim()).addValue("id", dbValues.idParam(userId))
        );
        return getUserProfile(userId);
    }

    @Transactional
    public void deleteUser(UUID userId, String password) {
        String hash = jdbc.queryForObject(
            "SELECT password_hash FROM users WHERE id = :id",
            Map.of("id", dbValues.idParam(userId)),
            String.class
        );
        if (hash == null || !passwordEncoder.matches(password, hash)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "비밀번호가 일치하지 않습니다.");
        }
        // Foreign keys with ON DELETE CASCADE remove all user-owned data cleanly
        jdbc.update("DELETE FROM users WHERE id = :id", Map.of("id", dbValues.idParam(userId)));
    }

    private String issueRefreshToken(UUID userId, UUID familyId, String deviceLabel) {
        String raw = JwtService.generateOpaqueToken();
        String hash = JwtService.sha256Hex(raw);
        Instant exp = Instant.now().plusSeconds(properties.jwt().refreshExpirationSeconds());
        jdbc.update(
            """
            INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, device_label, expires_at)
            VALUES (:id, :uid, :hash, :fid, :label, :exp)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(UUID.randomUUID()))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("hash", hash)
                .addValue("fid", dbValues.idParam(familyId))
                .addValue("label", deviceLabel != null && !deviceLabel.isBlank() ? deviceLabel : "Web Browser")
                .addValue("exp", Timestamp.from(exp))
        );
        return raw;
    }

    private String createVerificationToken(UUID userId, String type, long ttlSeconds) {
        String raw = JwtService.generateOpaqueToken();
        String hash = JwtService.sha256Hex(raw);
        Instant exp = Instant.now().plusSeconds(ttlSeconds);
        jdbc.update(
            """
            INSERT INTO verification_tokens (id, user_id, token_type, token_hash, expires_at)
            VALUES (:id, :uid, :type, :hash, :exp)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(UUID.randomUUID()))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("type", type)
                .addValue("hash", hash)
                .addValue("exp", Timestamp.from(exp))
        );
        return raw;
    }

    private UUID consumeVerificationToken(String rawToken, String type) {
        String hash = JwtService.sha256Hex(rawToken);
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT id, user_id, expires_at, used_at
            FROM verification_tokens
            WHERE token_hash = :hash AND token_type = :type
            """,
            new MapSqlParameterSource().addValue("hash", hash).addValue("type", type)
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "유효하지 않은 토큰입니다.");
        }
        Map<String, Object> row = rows.get(0);
        if (row.get("used_at") != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOKEN_USED", "이미 사용된 토큰입니다.");
        }
        if (DbValues.toInstant(row.get("expires_at")).isBefore(Instant.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOKEN_EXPIRED", "만료된 토큰입니다.");
        }
        jdbc.update(
            "UPDATE verification_tokens SET used_at = CURRENT_TIMESTAMP WHERE id = :id",
            Map.of("id", dbValues.idParam(DbValues.toUuid(row.get("id"))))
        );
        return DbValues.toUuid(row.get("user_id"));
    }

    private void seedDefaultsForUser(UUID userId) {
        Object[][] incomeCats = {
            {"월급", "#0F8A5F"}, {"부수입", "#16A36E"}, {"용돈", "#2AB382"},
            {"금융수익", "#0D9488"}, {"기타", "#6F7C75"}
        };
        Object[][] expenseCats = {
            {"식비", "#D9383A"}, {"카페·간식", "#E09F3E"}, {"교통", "#4F7CAC"},
            {"쇼핑", "#8B5CF6"}, {"주거·통신", "#0EA5E9"}, {"생활용품", "#14B8A6"},
            {"의료·건강", "#EC4899"}, {"문화·여가", "#6366F1"}, {"경조사", "#F97316"},
            {"기타", "#6F7C75"}
        };
        for (Object[] c : incomeCats) {
            insertCat(userId, (String) c[0], "INCOME", (String) c[1]);
        }
        for (Object[] c : expenseCats) {
            insertCat(userId, (String) c[0], "EXPENSE", (String) c[1]);
        }
        String[][] accounts = {
            {"현금", "현금"}, {"입출금 통장", "입출금 통장"}, {"저축·예금", "저축·예금"}
        };
        for (String[] a : accounts) {
            jdbc.update(
                """
                INSERT INTO accounts (id, user_id, name, account_type, initial_balance, is_active)
                VALUES (:id, :uid, :name, :type, 0, :isActive)
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(UUID.randomUUID()))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("name", a[0])
                    .addValue("type", a[1])
                    .addValue("isActive", dbValues.boolParam(true))
            );
        }
    }

    private void insertCat(UUID userId, String name, String type, String color) {
        jdbc.update(
            """
            INSERT INTO categories (id, user_id, name, tx_type, color, is_default)
            VALUES (:id, :uid, :name, :type, :color, :isDefault)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(UUID.randomUUID()))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("name", name)
                .addValue("type", type)
                .addValue("color", color)
                .addValue("isDefault", dbValues.boolParam(true))
        );
    }
}

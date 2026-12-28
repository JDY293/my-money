package com.mymoney.bank;

import com.mymoney.bank.BankSyncService.OAuthCallbackResult;
import com.mymoney.bank.BankSyncService.OAuthStateRecord;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.JwtService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * KFTC Open Banking OAuth 2.0 인증, 일회용 State 관리, Token Refresh 및 3-Phase Lock 서비스.
 * - 기존 BankSyncService에서 분리된 Spring Bean (트랜잭션 경계 및 동시성 Lock 순서 100% 보존).
 */
@Service
public class BankOAuthService {
    private static final long OAUTH_STATE_TTL_SECONDS = 600L; // 10 minutes
    private static final long TOKEN_REFRESH_LOCK_SECONDS = 60L;
    private static final long TOKEN_REFRESH_BACKOFF_SECONDS = 60L;

    private final NamedParameterJdbcTemplate jdbc;
    private final List<BankProviderAdapter> adapters;
    private final TokenCryptoService tokenCrypto;
    private final DbValues dbValues;
    private final long tokenRefreshBeforeSeconds;
    private final TransactionTemplate requiresNewTx;

    @Autowired
    public BankOAuthService(
        NamedParameterJdbcTemplate jdbc,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        DbValues dbValues,
        @Value("${app.bank.token-refresh-before-seconds:300}")
        long tokenRefreshBeforeSeconds,
        PlatformTransactionManager txManager
    ) {
        this.jdbc = jdbc;
        this.adapters = adapters;
        this.tokenCrypto = tokenCrypto;
        this.dbValues = dbValues;
        this.tokenRefreshBeforeSeconds = tokenRefreshBeforeSeconds;
        this.requiresNewTx = txManager != null ? new TransactionTemplate(txManager) : null;
        if (this.requiresNewTx != null) {
            this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        }
    }

    public BankOAuthService(
        NamedParameterJdbcTemplate jdbc,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        DbValues dbValues,
        long tokenRefreshBeforeSeconds
    ) {
        this(jdbc, adapters, tokenCrypto, dbValues, tokenRefreshBeforeSeconds, null);
    }

    private <T> T inRequiresNew(Supplier<T> action) {
        if (requiresNewTx != null) {
            return requiresNewTx.execute(status -> action.get());
        }
        return action.get();
    }

    public String buildOAuthAuthorizeUrl(UUID userId, String bankCode) {
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "로그인이 필요합니다.");
        }
        BankCatalog.ALL.stream()
            .filter(b -> b.code().equals(bankCode))
            .findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_BANK", "지원 목록에 없는 은행입니다."));

        BankProviderAdapter adapter = adapters.stream()
            .filter(a -> !a.isMock() && a.supports(bankCode))
            .findFirst()
            .orElseThrow(() -> new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "BANK_API_NOT_APPROVED",
                "실제 금융기관 OAuth API 이용 승인 및 Client 설정이 완료되지 않았습니다."
            ));

        String state = JwtService.generateOpaqueToken(); // 256-bit SecureRandom Base64URL
        String authUrl;
        try {
            authUrl = adapter.buildAuthorizationUrl(userId, bankCode, state);
        } catch (IllegalStateException ex) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "KFTC_CONFIG_MISSING", ex.getMessage());
        }

        Instant expiresAt = Instant.now().plusSeconds(OAUTH_STATE_TTL_SECONDS);
        jdbc.update(
            """
            INSERT INTO bank_oauth_states (id, user_id, bank_code, provider_code, state_hash, redirect_uri, status, expires_at)
            VALUES (:id, :uid, :bankCode, :providerCode, :stateHash, :redirectUri, 'PENDING', :expiresAt)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(UUID.randomUUID()))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("bankCode", bankCode)
                .addValue("providerCode", adapter.getProviderCode())
                .addValue("stateHash", JwtService.sha256Hex(state))
                .addValue("redirectUri", adapter.getRedirectUri())
                .addValue("expiresAt", Timestamp.from(expiresAt))
        );
        return authUrl;
    }

    /**
     * 일회용 OAuth state를 원자적으로 검증 및 CONSUMED 처리한다.
     * - 원문 state는 저장하지 않고 SHA-256 해시로만 조회한다.
     * - 동시 Callback 요청에서도 단일 요청만 UPDATE(1 row)에 성공해 중복 토큰 교환을 차단한다.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public OAuthStateRecord consumeOAuthState(String rawState, UUID expectedUserIdOrNull) {
        if (rawState == null || rawState.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OAUTH_STATE", "유효하지 않은 OAuth state입니다.");
        }
        String stateHash = JwtService.sha256Hex(rawState.trim());
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, user_id, bank_code, provider_code, redirect_uri, status, expires_at FROM bank_oauth_states WHERE state_hash = :hash",
            Map.of("hash", stateHash)
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OAUTH_STATE", "유효하지 않은 OAuth state입니다.");
        }
        Map<String, Object> row = rows.get(0);
        UUID stateId = DbValues.toUuid(row.get("id"));
        UUID stateUserId = DbValues.toUuid(row.get("user_id"));
        String status = (String) row.get("status");
        Instant expiresAt = DbValues.toInstant(row.get("expires_at"));

        if (expectedUserIdOrNull != null && !stateUserId.equals(expectedUserIdOrNull)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "OAUTH_STATE_USER_MISMATCH", "다른 사용자의 OAuth 요청입니다.");
        }
        if (!"PENDING".equals(status)) {
            throw new ApiException(HttpStatus.CONFLICT, "OAUTH_STATE_ALREADY_USED", "이미 사용되었거나 종료된 OAuth state입니다.");
        }
        Instant now = Instant.now();
        if (expiresAt == null || !expiresAt.isAfter(now)) {
            jdbc.update(
                "UPDATE bank_oauth_states SET status = 'EXPIRED' WHERE id = :id AND status = 'PENDING'",
                Map.of("id", dbValues.idParam(stateId))
            );
            throw new ApiException(HttpStatus.BAD_REQUEST, "OAUTH_STATE_EXPIRED", "OAuth state가 만료되었습니다.");
        }

        int claimed = jdbc.update(
            """
            UPDATE bank_oauth_states
            SET status = 'CONSUMED', consumed_at = :now
            WHERE id = :id AND status = 'PENDING' AND expires_at > :now
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(stateId))
                .addValue("now", Timestamp.from(now))
        );
        if (claimed == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "OAUTH_STATE_ALREADY_USED", "이미 처리 중인 OAuth state입니다.");
        }
        return new OAuthStateRecord(
            stateId,
            stateUserId,
            (String) row.get("bank_code"),
            (String) row.get("provider_code"),
            (String) row.get("redirect_uri")
        );
    }

    /**
     * KFTC OAuth 2.0 Callback 처리.
     * - 반드시 state를 먼저 원자적으로 검증·소비한 뒤에만 code를 사용한다.
     * - code, state, accessToken, refreshToken, clientSecret을 절대 로그에 출력하지 않는다.
     * - 임의 redirect_uri 파라미터는 허용하지 않고 서버에 저장된 고정 redirect_uri와 일치 검증한다.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public OAuthCallbackResult handleOAuthCallback(
        String code,
        String rawState,
        String error,
        UUID authenticatedUserIdOrNull
    ) {
        OAuthStateRecord stateRecord = consumeOAuthState(rawState, authenticatedUserIdOrNull);

        if (error != null && !error.isBlank()) {
            markOAuthStateFailed(stateRecord.id());
            throw new ApiException(HttpStatus.BAD_REQUEST, "OAUTH_PROVIDER_ERROR", "금융기관 OAuth 인증이 거부되었거나 실패했습니다.");
        }
        if (code == null || code.isBlank()) {
            markOAuthStateFailed(stateRecord.id());
            throw new ApiException(HttpStatus.BAD_REQUEST, "MISSING_AUTH_CODE", "Authorization Code가 누락되었습니다.");
        }

        BankProviderAdapter adapter = adapters.stream()
            .filter(a -> !a.isMock() && a.supports(stateRecord.bankCode()) && a.getProviderCode().equals(stateRecord.providerCode()))
            .findFirst()
            .orElseThrow(() -> {
                markOAuthStateFailed(stateRecord.id());
                return new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "BANK_API_NOT_APPROVED",
                    "실제 금융기관 OAuth API 이용 승인 및 Client 설정이 완료되지 않았습니다."
                );
            });

        if (!stateRecord.redirectUri().equals(adapter.getRedirectUri())) {
            markOAuthStateFailed(stateRecord.id());
            throw new ApiException(HttpStatus.BAD_REQUEST, "REDIRECT_URI_MISMATCH", "등록된 Callback URL과 일치하지 않습니다.");
        }

        BankProviderAdapter.OAuthTokens tokens;
        try {
            tokens = adapter.exchangeAuthorizationCode(code.trim());
        } catch (IllegalStateException ex) {
            markOAuthStateFailed(stateRecord.id());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "KFTC_CONFIG_MISSING", ex.getMessage());
        } catch (Exception ex) {
            markOAuthStateFailed(stateRecord.id());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "OAUTH_TOKEN_EXCHANGE_FAILED", "OAuth 토큰 교환에 실패했습니다.");
        }

        var bankMeta = BankCatalog.ALL.stream()
            .filter(b -> b.code().equals(stateRecord.bankCode()))
            .findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_BANK", "지원 목록에 없는 은행입니다."));

        List<String> existing = jdbc.queryForList(
            """
            SELECT id FROM bank_connections
            WHERE user_id = :uid AND provider_code = :provider AND bank_code = :code
            """,
            Map.of(
                "uid", dbValues.idParam(stateRecord.userId()),
                "provider", adapter.getProviderCode(),
                "code", bankMeta.code()
            ),
            String.class
        );

        UUID connectionId;
        if (existing.isEmpty()) {
            connectionId = UUID.randomUUID();
            jdbc.update(
                """
                INSERT INTO bank_connections (
                    id, user_id, provider_code, bank_code, bank_name, status,
                    auto_sync_enabled, is_mock, access_token_enc, refresh_token_enc,
                    token_expires_at, consent_scope, external_user_seq_no
                ) VALUES (
                    :id, :uid, :provider, :code, :name, 'CONNECTED',
                    :autoSync, :isMock, :at, :rt,
                    :exp, :scope, :seqNo
                )
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(connectionId))
                    .addValue("uid", dbValues.idParam(stateRecord.userId()))
                    .addValue("provider", adapter.getProviderCode())
                    .addValue("code", bankMeta.code())
                    .addValue("name", bankMeta.name())
                    .addValue("autoSync", dbValues.boolParam(false))
                    .addValue("isMock", dbValues.boolParam(false))
                    .addValue("at", tokenCrypto.encrypt(tokens.accessToken()))
                    .addValue("rt", tokenCrypto.encrypt(tokens.refreshToken()))
                    .addValue("exp", tokens.expiresAt() != null ? Timestamp.from(tokens.expiresAt()) : null)
                    .addValue("scope", tokens.scope())
                    .addValue("seqNo", tokens.userSeqNo())
            );
        } else {
            connectionId = DbValues.toUuid(existing.get(0));
            jdbc.update(
                """
                UPDATE bank_connections
                SET status = 'CONNECTED',
                    is_mock = :isMock,
                    access_token_enc = :at,
                    refresh_token_enc = :rt,
                    token_expires_at = :exp,
                    consent_scope = :scope,
                    external_user_seq_no = :seqNo,
                    failure_reason = NULL,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id AND user_id = :uid
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(connectionId))
                    .addValue("uid", dbValues.idParam(stateRecord.userId()))
                    .addValue("isMock", dbValues.boolParam(false))
                    .addValue("at", tokenCrypto.encrypt(tokens.accessToken()))
                    .addValue("rt", tokenCrypto.encrypt(tokens.refreshToken()))
                    .addValue("exp", tokens.expiresAt() != null ? Timestamp.from(tokens.expiresAt()) : null)
                    .addValue("scope", tokens.scope())
                    .addValue("seqNo", tokens.userSeqNo())
            );
        }

        return new OAuthCallbackResult(connectionId, bankMeta.code(), bankMeta.name(), "CONNECTED", adapter.isTestbed());
    }

    private void markOAuthStateFailed(UUID stateId) {
        jdbc.update(
            "UPDATE bank_oauth_states SET status = 'FAILED' WHERE id = :id",
            Map.of("id", dbValues.idParam(stateId))
        );
    }

    private record RefreshLockClaim(
        String immediateAccessToken,
        UUID ownerToken,
        String bankCode,
        String providerCode,
        String rawRefresh,
        String refreshEnc,
        String consentScope
    ) {}

    /**
     * Access Token 자동 갱신 (3단계 트랜잭션 분리).
     * 1) Tx1 (REQUIRES_NEW, 즉시 COMMIT): 상태/만료/backoff 확인 + owner_token 기반 원자적 잠금 획득
     * 2) 트랜잭션 외부: 외부 HTTP Refresh API 호출 (DB Connection 및 Row Lock 미점유)
     * 3) Tx2 (REQUIRES_NEW, 즉시 COMMIT): owner_token 일치 검증 후 토큰 저장/상태 변경 및 잠금 해제
     */
    public String ensureValidAccessToken(UUID userId, UUID connectionId) {
        RefreshLockClaim claim = inRequiresNew(() -> acquireRefreshLock(userId, connectionId));
        if (claim.immediateAccessToken() != null) {
            return claim.immediateAccessToken();
        }
        if (claim.ownerToken() == null) {
            return null; // Mock connection
        }

        boolean lockReleased = false;
        try {
            BankProviderAdapter adapter = adapters.stream()
                .filter(a -> !a.isMock() && a.supports(claim.bankCode()) && a.getProviderCode().equals(claim.providerCode()))
                .findFirst()
                .orElseThrow(() -> new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "BANK_API_NOT_APPROVED",
                    "실제 금융기관 OAuth API 이용 승인 및 Client 설정이 완료되지 않았습니다."
                ));

            // External HTTP call executed OUTSIDE any DB transaction (no DB connection/row lock held)
            BankProviderAdapter.OAuthTokens refreshed;
            try {
                refreshed = adapter.refreshAccessToken(claim.rawRefresh());
            } catch (BankProviderAdapter.RefreshTokenExpiredException ex) {
                inRequiresNew(() -> {
                    markConnectionExpiredIfOwner(userId, connectionId, claim.ownerToken(),
                        "Refresh Token 만료 또는 폐기: 재연결이 필요합니다.");
                    return null;
                });
                lockReleased = true;
                throw new ApiException(HttpStatus.UNAUTHORIZED, "OAUTH_TOKEN_EXPIRED", "인증이 만료되었습니다. 계좌를 다시 연결해 주세요.");
            } catch (IllegalStateException ex) {
                inRequiresNew(() -> {
                    updateRefreshFailureWithBackoffIfOwner(userId, connectionId, claim.ownerToken(),
                        "OAuth 설정 오류로 토큰을 갱신할 수 없습니다.", null);
                    return null;
                });
                lockReleased = true;
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "KFTC_CONFIG_MISSING", ex.getMessage());
            } catch (Exception ex) {
                Instant nextAttempt = Instant.now().plusSeconds(TOKEN_REFRESH_BACKOFF_SECONDS);
                inRequiresNew(() -> {
                    updateRefreshFailureWithBackoffIfOwner(userId, connectionId, claim.ownerToken(),
                        "일시적 오류로 토큰 갱신에 실패했습니다: " + ex.getClass().getSimpleName(), nextAttempt);
                    return null;
                });
                lockReleased = true;
                throw new ApiException(HttpStatus.BAD_GATEWAY, "OAUTH_REFRESH_TRANSIENT_ERROR", "일시적 네트워크 오류로 토큰 갱신에 실패했습니다.");
            }

            // Tx2 (REQUIRES_NEW): Save refreshed tokens and release lock ONLY if owner_token matches
            String newAccessEnc = tokenCrypto.encrypt(refreshed.accessToken());
            String nextRefreshEnc = (refreshed.refreshToken() != null && !refreshed.refreshToken().isBlank())
                ? tokenCrypto.encrypt(refreshed.refreshToken())
                : claim.refreshEnc();
            String nextScope = (refreshed.scope() != null && !refreshed.scope().isBlank())
                ? refreshed.scope()
                : claim.consentScope();

            int updated = inRequiresNew(() -> jdbc.update(
                """
                UPDATE bank_connections
                SET access_token_enc = :at,
                    refresh_token_enc = :rt,
                    token_expires_at = :exp,
                    consent_scope = :scope,
                    status = 'CONNECTED',
                    failure_reason = NULL,
                    next_refresh_attempt_at = NULL,
                    token_refresh_lock_until = NULL,
                    token_refresh_lock_owner = NULL,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id AND user_id = :uid AND token_refresh_lock_owner = :owner
                """,
                new MapSqlParameterSource()
                    .addValue("at", newAccessEnc)
                    .addValue("rt", nextRefreshEnc)
                    .addValue("exp", refreshed.expiresAt() != null ? Timestamp.from(refreshed.expiresAt()) : null)
                    .addValue("scope", nextScope)
                    .addValue("id", dbValues.idParam(connectionId))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("owner", dbValues.idParam(claim.ownerToken()))
            ));
            lockReleased = true;
            if (updated == 0) {
                throw new ApiException(
                    HttpStatus.CONFLICT,
                    "TOKEN_REFRESH_LOCK_LOST",
                    "토큰 갱신 잠금이 만료되어 다른 요청에 의해 인수되었습니다."
                );
            }
            return refreshed.accessToken();
        } finally {
            if (!lockReleased) {
                inRequiresNew(() -> {
                    releaseRefreshLockIfOwner(userId, connectionId, claim.ownerToken());
                    return null;
                });
            }
        }
    }

    private RefreshLockClaim acquireRefreshLock(UUID userId, UUID connectionId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT id, bank_code, provider_code, status, is_mock,
                   access_token_enc, refresh_token_enc, token_expires_at,
                   consent_scope, next_refresh_attempt_at
            FROM bank_connections
            WHERE id = :id AND user_id = :uid
            """,
            Map.of("id", dbValues.idParam(connectionId), "uid", dbValues.idParam(userId))
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "연결 정보를 찾을 수 없습니다.");
        }
        Map<String, Object> row = rows.get(0);
        boolean isMock = Boolean.TRUE.equals(row.get("is_mock"))
            || (row.get("is_mock") instanceof Number n && n.intValue() != 0);
        if (isMock) {
            return new RefreshLockClaim(null, null, null, null, null, null, null);
        }
        if ("EXPIRED".equals(row.get("status"))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "OAUTH_TOKEN_EXPIRED", "인증이 만료되었습니다. 계좌를 다시 연결해 주세요.");
        }

        Instant now = Instant.now();
        Instant threshold = now.plusSeconds(tokenRefreshBeforeSeconds);
        String accessEnc = (String) row.get("access_token_enc");
        Instant expiresAt = DbValues.toInstant(row.get("token_expires_at"));
        if (accessEnc != null && !accessEnc.isBlank() && expiresAt != null && expiresAt.isAfter(threshold)) {
            return new RefreshLockClaim(tokenCrypto.decrypt(accessEnc), null, null, null, null, null, null);
        }

        Instant nextAttemptAt = DbValues.toInstant(row.get("next_refresh_attempt_at"));
        if (nextAttemptAt != null && nextAttemptAt.isAfter(now)) {
            throw new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "OAUTH_REFRESH_BACKOFF",
                "일시적 오류 후 재시도 대기 중입니다. 잠시 후 다시 시도해 주세요."
            );
        }

        UUID ownerToken = UUID.randomUUID();
        Instant lockUntil = now.plusSeconds(TOKEN_REFRESH_LOCK_SECONDS);
        int claimed = jdbc.update(
            """
            UPDATE bank_connections
            SET token_refresh_lock_until = :lockUntil,
                token_refresh_lock_owner = :owner,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid
              AND (token_refresh_lock_until IS NULL OR token_refresh_lock_until < CURRENT_TIMESTAMP)
            """,
            new MapSqlParameterSource()
                .addValue("lockUntil", Timestamp.from(lockUntil))
                .addValue("owner", dbValues.idParam(ownerToken))
                .addValue("id", dbValues.idParam(connectionId))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (claimed == 0) {
            List<Map<String, Object>> reloaded = jdbc.queryForList(
                "SELECT access_token_enc, token_expires_at, status FROM bank_connections WHERE id = :id AND user_id = :uid",
                Map.of("id", dbValues.idParam(connectionId), "uid", dbValues.idParam(userId))
            );
            if (!reloaded.isEmpty()) {
                Map<String, Object> r = reloaded.get(0);
                if ("EXPIRED".equals(r.get("status"))) {
                    throw new ApiException(HttpStatus.UNAUTHORIZED, "OAUTH_TOKEN_EXPIRED", "인증이 만료되었습니다. 계좌를 다시 연결해 주세요.");
                }
                String freshAt = (String) r.get("access_token_enc");
                Instant freshExp = DbValues.toInstant(r.get("token_expires_at"));
                if (freshAt != null && !freshAt.isBlank() && freshExp != null && freshExp.isAfter(threshold)) {
                    return new RefreshLockClaim(tokenCrypto.decrypt(freshAt), null, null, null, null, null, null);
                }
            }
            throw new ApiException(HttpStatus.CONFLICT, "TOKEN_REFRESH_IN_PROGRESS", "해당 계좌의 토큰 갱신이 이미 진행 중입니다.");
        }

        // Re-read inside lock: verify ownership, EXPIRED status, backoff, and whether already refreshed
        List<Map<String, Object>> lockedRows = jdbc.queryForList(
            """
            SELECT status, bank_code, provider_code, access_token_enc, refresh_token_enc,
                   token_expires_at, consent_scope, next_refresh_attempt_at
            FROM bank_connections WHERE id = :id AND user_id = :uid
            """,
            Map.of("id", dbValues.idParam(connectionId), "uid", dbValues.idParam(userId))
        );
        if (lockedRows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "연결 정보를 찾을 수 없습니다.");
        }
        Map<String, Object> locked = lockedRows.get(0);
        if ("EXPIRED".equals(locked.get("status"))) {
            releaseRefreshLockIfOwner(userId, connectionId, ownerToken);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "OAUTH_TOKEN_EXPIRED", "인증이 만료되었습니다. 계좌를 다시 연결해 주세요.");
        }
        String curAt = (String) locked.get("access_token_enc");
        Instant curExp = DbValues.toInstant(locked.get("token_expires_at"));
        if (curAt != null && !curAt.isBlank() && curExp != null && curExp.isAfter(threshold)) {
            releaseRefreshLockIfOwner(userId, connectionId, ownerToken);
            return new RefreshLockClaim(tokenCrypto.decrypt(curAt), null, null, null, null, null, null);
        }
        Instant curNextAttempt = DbValues.toInstant(locked.get("next_refresh_attempt_at"));
        if (curNextAttempt != null && curNextAttempt.isAfter(now)) {
            releaseRefreshLockIfOwner(userId, connectionId, ownerToken);
            throw new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "OAUTH_REFRESH_BACKOFF",
                "일시적 오류 후 재시도 대기 중입니다. 잠시 후 다시 시도해 주세요."
            );
        }

        String refreshEnc = (String) locked.get("refresh_token_enc");
        String rawRefresh = tokenCrypto.decrypt(refreshEnc);
        if (rawRefresh == null || rawRefresh.isBlank()) {
            markConnectionExpiredIfOwner(userId, connectionId, ownerToken, "저장된 Refresh Token이 없어 재연결이 필요합니다.");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "OAUTH_TOKEN_EXPIRED", "인증이 만료되었습니다. 계좌를 다시 연결해 주세요.");
        }

        return new RefreshLockClaim(
            null,
            ownerToken,
            (String) locked.get("bank_code"),
            (String) locked.get("provider_code"),
            rawRefresh,
            refreshEnc,
            (String) locked.get("consent_scope")
        );
    }

    private void releaseRefreshLockIfOwner(UUID userId, UUID connectionId, UUID ownerToken) {
        jdbc.update(
            """
            UPDATE bank_connections
            SET token_refresh_lock_until = NULL, token_refresh_lock_owner = NULL
            WHERE id = :id AND user_id = :uid AND token_refresh_lock_owner = :owner
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(connectionId))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("owner", dbValues.idParam(ownerToken))
        );
    }

    private void markConnectionExpiredIfOwner(UUID userId, UUID connectionId, UUID ownerToken, String reason) {
        jdbc.update(
            """
            UPDATE bank_connections
            SET status = 'EXPIRED',
                failure_reason = :reason,
                token_refresh_lock_until = NULL,
                token_refresh_lock_owner = NULL,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid AND token_refresh_lock_owner = :owner
            """,
            new MapSqlParameterSource()
                .addValue("reason", reason)
                .addValue("id", dbValues.idParam(connectionId))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("owner", dbValues.idParam(ownerToken))
        );
    }

    private void updateRefreshFailureWithBackoffIfOwner(
        UUID userId,
        UUID connectionId,
        UUID ownerToken,
        String reason,
        Instant nextAttemptAt
    ) {
        jdbc.update(
            """
            UPDATE bank_connections
            SET failure_reason = :reason,
                next_refresh_attempt_at = :nextAttempt,
                token_refresh_lock_until = NULL,
                token_refresh_lock_owner = NULL,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid AND token_refresh_lock_owner = :owner
            """,
            new MapSqlParameterSource()
                .addValue("reason", reason)
                .addValue("nextAttempt", nextAttemptAt != null ? Timestamp.from(nextAttemptAt) : null)
                .addValue("id", dbValues.idParam(connectionId))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("owner", dbValues.idParam(ownerToken))
        );
    }

    public long getTokenRefreshBeforeSeconds() {
        return tokenRefreshBeforeSeconds;
    }

    @Transactional
    public void storeEncryptedTokens(UUID userId, UUID connectionId, String accessToken, String refreshToken, Instant expiresAt, String scope) {
        jdbc.update(
            """
            UPDATE bank_connections
            SET access_token_enc = :at, refresh_token_enc = :rt, token_expires_at = :exp,
                consent_scope = :scope, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid
            """,
            new MapSqlParameterSource()
                .addValue("at", tokenCrypto.encrypt(accessToken))
                .addValue("rt", tokenCrypto.encrypt(refreshToken))
                .addValue("exp", expiresAt != null ? Timestamp.from(expiresAt) : null)
                .addValue("scope", scope)
                .addValue("id", dbValues.idParam(connectionId))
                .addValue("uid", dbValues.idParam(userId))
        );
    }
}

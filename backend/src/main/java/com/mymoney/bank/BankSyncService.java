package com.mymoney.bank;

import com.mymoney.bank.BankDtos.BankCatalogItemDto;
import com.mymoney.bank.BankDtos.BankConnectionDto;
import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import com.mymoney.bank.BankDtos.SyncLogDto;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.AppProperties;
import com.mymoney.config.JwtService;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BankSyncService {
    private static final long OAUTH_STATE_TTL_SECONDS = 600L; // 10 minutes
    private static final long TOKEN_REFRESH_LOCK_SECONDS = 60L;
    private static final long TOKEN_REFRESH_BACKOFF_SECONDS = 60L;
    private static final Set<String> VALID_TX_STATUSES = Set.of("NORMAL", "CANCELED", "CORRECTED");
    private static final Set<String> VALID_TX_TYPES = Set.of("INCOME", "EXPENSE", "TRANSFER");

    public record SyncIngestResult(int inserted, int skippedDuplicates) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties properties;
    private final List<BankProviderAdapter> adapters;
    private final TokenCryptoService tokenCrypto;
    private final TransactionCategorizer categorizer;
    private final DbValues dbValues;
    private final long tokenRefreshBeforeSeconds;
    private final TransactionTemplate requiresNewTx;
    private final Set<UUID> runningConnections = ConcurrentHashMap.newKeySet();

    @org.springframework.beans.factory.annotation.Autowired
    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        TransactionCategorizer categorizer,
        DbValues dbValues,
        @org.springframework.beans.factory.annotation.Value("${app.bank.token-refresh-before-seconds:300}")
        long tokenRefreshBeforeSeconds,
        PlatformTransactionManager txManager
    ) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.adapters = adapters;
        this.tokenCrypto = tokenCrypto;
        this.categorizer = categorizer;
        this.dbValues = dbValues;
        this.tokenRefreshBeforeSeconds = tokenRefreshBeforeSeconds;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        TransactionCategorizer categorizer,
        DbValues dbValues,
        long tokenRefreshBeforeSeconds
    ) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.adapters = adapters;
        this.tokenCrypto = tokenCrypto;
        this.categorizer = categorizer;
        this.dbValues = dbValues;
        this.tokenRefreshBeforeSeconds = tokenRefreshBeforeSeconds;
        this.requiresNewTx = null;
    }

    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        TransactionCategorizer categorizer,
        DbValues dbValues
    ) {
        this(jdbc, properties, adapters, tokenCrypto, categorizer, dbValues, 300L);
    }

    private <T> T inRequiresNew(java.util.function.Supplier<T> action) {
        if (requiresNewTx != null) {
            return requiresNewTx.execute(status -> action.get());
        }
        return action.get();
    }

    public List<BankCatalogItemDto> listCatalog(UUID userIdOrNull) {
        List<BankConnectionDto> conns = userIdOrNull != null ? listConnections(userIdOrNull) : List.of();
        boolean hasRealAdapter = adapters.stream().anyMatch(a -> !a.isMock());
        return BankCatalog.ALL.stream().map(b -> {
            BankConnectionDto conn = conns.stream().filter(c -> c.bankCode().equals(b.code())).findFirst().orElse(null);
            if (conn != null) {
                return new BankCatalogItemDto(
                    b.code(), b.name(), b.shortLabel(), b.brandColor(),
                    conn.status(), conn.connectedAccountCount(), conn.id(), conn.lastSyncedAt(),
                    conn.isMock() ? "테스트 연동 (Mock)" : "연동됨"
                );
            }
            if (hasRealAdapter) {
                boolean isTestbed = adapters.stream().anyMatch(a -> !a.isMock() && a.isTestbed());
                return new BankCatalogItemDto(
                    b.code(), b.name(), b.shortLabel(), b.brandColor(),
                    isTestbed ? "MOCK_READY" : "NOT_CONNECTED", 0, null, null,
                    isTestbed ? "오픈뱅킹 테스트베드 (운영 승인 별도 필요)" : "연동 가능"
                );
            }
            String status = properties.bank().mockEnabled() ? "MOCK_READY" : "PREPARING";
            String note = properties.bank().mockEnabled()
                ? "운영 연동 준비 중 · 개발 Mock 테스트 가능"
                : "금융 API 계약 확정 전 연동 준비 중";
            return new BankCatalogItemDto(b.code(), b.name(), b.shortLabel(), b.brandColor(), status, 0, null, null, note);
        }).toList();
    }

    public record OAuthStateRecord(UUID id, UUID userId, String bankCode, String providerCode, String redirectUri) {}
    public record OAuthCallbackResult(UUID connectionId, String bankCode, String bankName, String status, boolean isTestbed) {}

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

    public TransactionCategorizer.Classification previewCategory(String txType, String counterparty, String memo) {
        return categorizer.classify(txType, counterparty, memo);
    }

    /**
     * 외부 거래 ID가 없는 API를 위한 보조 중복 식별 해시 (SHA-256).
     * 날짜+금액만으로 중복 처리하지 않고 기관, 계좌, 일시, 금액, 유형, 거래처, 잔액을 조합한다.
     */
    public static String buildFallbackTxHash(
        String bankCode,
        String accountKey,
        String dateTime,
        long amount,
        String txType,
        String counterparty,
        Long balanceAfter
    ) {
        String raw = String.join("|",
            nullToEmpty(bankCode),
            nullToEmpty(accountKey),
            nullToEmpty(dateTime),
            String.valueOf(amount),
            nullToEmpty(txType),
            nullToEmpty(counterparty),
            balanceAfter == null ? "" : String.valueOf(balanceAfter)
        );
        return JwtService.sha256Hex(raw);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    public List<BankConnectionDto> listConnections(UUID userId) {
        return jdbc.query(
            """
            SELECT bc.*, (SELECT COUNT(*) FROM accounts a WHERE a.user_id = :uid AND a.bank_connection_id = bc.id) AS acc_count
            FROM bank_connections bc
            WHERE bc.user_id = :uid
            ORDER BY bc.created_at DESC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> {
                Timestamp syncTs = rs.getTimestamp("last_synced_at");
                return new BankConnectionDto(
                    DbValues.getUuid(rs, "id"),
                    rs.getString("bank_code"),
                    rs.getString("bank_name"),
                    rs.getString("status"),
                    DbValues.getBool(rs, "auto_sync_enabled"),
                    rs.getInt("acc_count"),
                    syncTs != null ? syncTs.toInstant() : DbValues.getInstant(rs, "last_synced_at"),
                    rs.getString("last_sync_status"),
                    rs.getInt("last_inserted_count"),
                    rs.getInt("last_skipped_dup_count"),
                    rs.getString("failure_reason"),
                    DbValues.getBool(rs, "is_mock")
                );
            }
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
     * - TransactionTemplate(REQUIRES_NEW)을 직접 사용하므로 runManualSync() 등 같은 클래스 호출에서도
     *   Self-invocation에 의한 @Transactional 프록시 우회가 발생하지 않는다.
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

    @Transactional
    public BankConnectionDto connectMock(UUID userId, String bankCode) {
        if (!properties.bank().mockEnabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "BANK_API_NOT_CONFIGURED", "실제 금융 API 계약 확정 전에는 연동할 수 없습니다.");
        }
        var bank = BankCatalog.ALL.stream()
            .filter(b -> b.code().equals(bankCode))
            .findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_BANK", "지원 목록에 없는 은행입니다."));
        UUID id = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO bank_connections (id, user_id, provider_code, bank_code, bank_name, status, auto_sync_enabled, is_mock)
            VALUES (:id, :uid, 'MOCK_DEV_PROVIDER', :code, :name, 'CONNECTED', :autoSyncEnabled, :isMock)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("code", bank.code())
                .addValue("name", bank.name())
                .addValue("autoSyncEnabled", dbValues.boolParam(false))
                .addValue("isMock", dbValues.boolParam(true))
        );
        return listConnections(userId).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public BankConnectionDto setAutoSync(UUID userId, UUID connectionId, boolean enabled) {
        int updated = jdbc.update(
            "UPDATE bank_connections SET auto_sync_enabled = :enabled, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND user_id = :uid",
            new MapSqlParameterSource()
                .addValue("enabled", dbValues.boolParam(enabled))
                .addValue("id", dbValues.idParam(connectionId))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "연결 정보를 찾을 수 없습니다.");
        return listConnections(userId).stream().filter(c -> c.id().equals(connectionId)).findFirst().orElseThrow();
    }

    @Transactional
    public void disconnect(UUID userId, UUID connectionId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT bank_code, access_token_enc, external_user_seq_no FROM bank_connections WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(connectionId), "uid", dbValues.idParam(userId))
        );
        if (!rows.isEmpty()) {
            Map<String, Object> r = rows.get(0);
            String bankCode = (String) r.get("bank_code");
            String encToken = (String) r.get("access_token_enc");
            String seqNo = (String) r.get("external_user_seq_no");
            if (encToken != null && !encToken.isBlank()) {
                try {
                    adapters.stream()
                        .filter(a -> !a.isMock() && a.supports(bankCode))
                        .findFirst()
                        .ifPresent(a -> a.revokeConnection(tokenCrypto.decrypt(encToken), seqNo));
                } catch (Exception ex) {
                    // Remote revoke failure is separated from local token cleanup; never log token values
                    jdbc.update(
                        "UPDATE bank_connections SET failure_reason = :reason, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND user_id = :uid",
                        new MapSqlParameterSource()
                            .addValue("reason", "원격 연결 해제 실패(로컬 토큰 폐기 진행): " + ex.getClass().getSimpleName())
                            .addValue("id", dbValues.idParam(connectionId))
                            .addValue("uid", dbValues.idParam(userId))
                    );
                }
            }
            // Always clear encrypted tokens locally before removing the connection record
            jdbc.update(
                "UPDATE bank_connections SET access_token_enc = NULL, refresh_token_enc = NULL WHERE id = :id AND user_id = :uid",
                Map.of("id", dbValues.idParam(connectionId), "uid", dbValues.idParam(userId))
            );
        }
        jdbc.update(
            "DELETE FROM bank_connections WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(connectionId), "uid", dbValues.idParam(userId))
        );
    }

    @Transactional
    public SyncLogDto runManualSync(UUID userId, UUID connectionId) {
        if (!runningConnections.add(connectionId)) {
            throw new ApiException(HttpStatus.CONFLICT, "SYNC_ALREADY_RUNNING", "해당 계좌의 동기화가 이미 진행 중입니다.");
        }
        try {
            BankConnectionDto conn = listConnections(userId).stream()
                .filter(c -> c.id().equals(connectionId))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "연결 정보를 찾을 수 없습니다."));

            Instant started = Instant.now();
            UUID jobId = UUID.randomUUID();
            jdbc.update(
                """
                INSERT INTO sync_jobs (id, user_id, bank_connection_id, trigger_type, status, started_at)
                VALUES (:id, :uid, :cid, 'MANUAL', 'RUNNING', :started)
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(jobId))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("cid", dbValues.idParam(connectionId))
                    .addValue("started", Timestamp.from(started))
            );

            BankProviderAdapter adapter = adapters.stream()
                .filter(a -> a.supports(conn.bankCode()))
                .findFirst()
                .orElse(null);

            String status;
            int fetched = 0;
            int inserted = 0;
            int skipped = 0;
            String errorMessage = null;
            boolean isMock = adapter != null && adapter.isMock();

            if (adapter == null) {
                status = "FAILED";
                errorMessage = "금융 API Provider가 아직 구성되지 않았습니다.";
            } else if ("EXPIRED".equals(conn.status())) {
                status = "FAILED";
                errorMessage = "인증 만료로 동기화할 수 없습니다. 재연결을 진행해 주세요.";
            } else {
                if (!adapter.isMock()) {
                    ensureValidAccessToken(userId, connectionId);
                }
                var rows = adapter.fetchTransactions(userId, conn.bankCode(), LocalDate.now().minusDays(3), LocalDate.now());
                fetched = rows.size();
                if (!rows.isEmpty()) {
                    SyncIngestResult ingest = ingestExternalTransactions(userId, connectionId, conn.bankCode(), rows);
                    inserted = ingest.inserted();
                    skipped = ingest.skippedDuplicates();
                }
                status = "SUCCESS";
            }

            Instant finished = Instant.now();
            UUID logId = UUID.randomUUID();
            jdbc.update(
                "UPDATE sync_jobs SET status = :st, finished_at = :fin WHERE id = :id",
                new MapSqlParameterSource()
                    .addValue("st", "FAILED".equals(status) ? "FAILED" : "COMPLETED")
                    .addValue("fin", Timestamp.from(finished))
                    .addValue("id", dbValues.idParam(jobId))
            );
            jdbc.update(
                """
                INSERT INTO sync_logs (
                    id, user_id, bank_connection_id, sync_job_id, trigger_type, status,
                    fetched_count, inserted_count, skipped_duplicate_count, error_message, is_mock, started_at, finished_at
                ) VALUES (
                    :id, :uid, :cid, :jid, 'MANUAL', :st, :fetched, :inserted, :skipped, :err, :mock, :started, :fin
                )
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(logId))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("cid", dbValues.idParam(connectionId))
                    .addValue("jid", dbValues.idParam(jobId))
                    .addValue("st", status)
                    .addValue("fetched", fetched)
                    .addValue("inserted", inserted)
                    .addValue("skipped", skipped)
                    .addValue("err", errorMessage)
                    .addValue("mock", dbValues.boolParam(isMock))
                    .addValue("started", Timestamp.from(started))
                    .addValue("fin", Timestamp.from(finished))
            );
            jdbc.update(
                """
                UPDATE bank_connections
                SET last_synced_at = :fin, last_sync_status = :st,
                    last_inserted_count = :ins, last_skipped_dup_count = :skip,
                    failure_reason = :err, updated_at = CURRENT_TIMESTAMP
                WHERE id = :cid AND user_id = :uid
                """,
                new MapSqlParameterSource()
                    .addValue("fin", Timestamp.from(finished))
                    .addValue("st", status)
                    .addValue("ins", inserted)
                    .addValue("skip", skipped)
                    .addValue("err", errorMessage)
                    .addValue("cid", dbValues.idParam(connectionId))
                    .addValue("uid", dbValues.idParam(userId))
            );

            return new SyncLogDto(logId, connectionId, conn.bankName(), "MANUAL", status, fetched, inserted, skipped, errorMessage, started, finished, isMock);
        } finally {
            runningConnections.remove(connectionId);
        }
    }

    /**
     * 금융기관 Provider Adapter에서 수집된 외부 거래내역을 검증 후 DB에 반영한다.
     * - 일반 수동 거래 생성 API(POST /api/transactions)와 분리되어 있으며,
     *   NORMAL / CANCELED / CORRECTED 상태 및 original_tx_id 관계는 이 경로에서만 저장한다.
     * - 동일 사용자의 기존 거래만 원거래로 참조할 수 있으며 자기 자신 참조 및 타 사용자 참조를 차단한다.
     * - 중복 재수집 시 중복 저장을 방지하고 USER 수정 카테고리 및 기존 원거래 관계를 보존한다.
     */
    @Transactional
    public SyncIngestResult ingestExternalTransactions(
        UUID userId,
        UUID connectionId,
        String bankCode,
        List<ExternalTransactionDto> rows
    ) {
        if (rows == null || rows.isEmpty()) {
            return new SyncIngestResult(0, 0);
        }
        // Verify connection belongs to this user
        Integer connExists = jdbc.queryForObject(
            "SELECT COUNT(*) FROM bank_connections WHERE id = :cid AND user_id = :uid",
            Map.of("cid", dbValues.idParam(connectionId), "uid", dbValues.idParam(userId)),
            Integer.class
        );
        if (connExists == null || connExists == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "연결 정보를 찾을 수 없습니다.");
        }

        int inserted = 0;
        int skipped = 0;

        for (ExternalTransactionDto dto : rows) {
            if (dto == null || dto.txDate() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EXTERNAL_TX", "외부 거래 날짜가 누락되었습니다.");
            }
            if (dto.amount() <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_AMOUNT", "거래 금액은 0보다 커야 합니다.");
            }
            String txType = dto.txType() == null ? "" : dto.txType().trim().toUpperCase();
            if (!VALID_TX_TYPES.contains(txType)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TX_TYPE", "지원하지 않는 거래 유형입니다: " + txType);
            }
            String txStatus = (dto.txStatus() == null || dto.txStatus().isBlank())
                ? "NORMAL"
                : dto.txStatus().trim().toUpperCase();
            if (!VALID_TX_STATUSES.contains(txStatus)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TX_STATUS", "지원하지 않는 거래 상태입니다: " + txStatus);
            }

            String counterparty = dto.counterpartyName() != null ? dto.counterpartyName() : dto.title();
            String fallbackHash = buildFallbackTxHash(
                bankCode,
                dto.externalAccountId(),
                dto.txDate().toString(),
                dto.amount(),
                txType,
                counterparty,
                dto.balanceAfter()
            );
            String externalTxId = (dto.externalTxId() == null || dto.externalTxId().isBlank())
                ? fallbackHash
                : dto.externalTxId().trim();

            // Duplicate check 1: external_transaction_map (user + connection + external_tx_id)
            Integer mapDup = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM external_transaction_map
                WHERE user_id = :uid AND bank_connection_id = :cid AND external_tx_id = :extId
                """,
                Map.of(
                    "uid", dbValues.idParam(userId),
                    "cid", dbValues.idParam(connectionId),
                    "extId", externalTxId
                ),
                Integer.class
            );
            if (mapDup != null && mapDup > 0) {
                skipped++;
                continue;
            }

            // Duplicate check 2: transactions table (user + BANK_API + external_tx_id/import_hash)
            Integer txDup = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM transactions
                WHERE user_id = :uid AND source_type = 'BANK_API'
                  AND (external_tx_id = :extId OR import_hash = :hash)
                """,
                Map.of(
                    "uid", dbValues.idParam(userId),
                    "extId", externalTxId,
                    "hash", fallbackHash
                ),
                Integer.class
            );
            if (txDup != null && txDup > 0) {
                skipped++;
                continue;
            }

            // Resolve and validate original_tx_id (same user, non-self, must exist)
            UUID originalTxUuid = null;
            if (dto.originalExternalTxId() != null && !dto.originalExternalTxId().isBlank()) {
                String origExtId = dto.originalExternalTxId().trim();
                if (origExtId.equals(externalTxId)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_ORIGINAL_TX", "자기 자신을 원거래로 지정할 수 없습니다.");
                }
                originalTxUuid = findUserTransactionByExternalId(userId, connectionId, origExtId);
                if (originalTxUuid == null) {
                    throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "ORIGINAL_TX_NOT_FOUND",
                        "참조할 원거래를 찾을 수 없거나 접근 권한이 없습니다."
                    );
                }
            }

            UUID txId = UUID.randomUUID();
            if (originalTxUuid != null && originalTxUuid.equals(txId)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_ORIGINAL_TX", "자기 자신을 원거래로 지정할 수 없습니다.");
            }

            UUID accountId = resolveAccountId(userId, connectionId, dto.externalAccountId());
            TransactionCategorizer.Classification classification = categorizer.classify(txType, counterparty, dto.memo());
            UUID categoryId = resolveCategoryId(userId, txType, classification.categoryName());

            String title = dto.title() == null ? "" : dto.title();
            String memo = dto.memo() == null ? "" : dto.memo();

            jdbc.update(
                """
                INSERT INTO transactions (
                    id, user_id, tx_type, amount, tx_date, category_id, account_id,
                    title, memo, source_type, external_tx_id, import_hash,
                    tx_status, original_tx_id, category_source, category_confidence,
                    counterparty_name, balance_after
                ) VALUES (
                    :id, :uid, :type, :amount, :txDate, :catId, :accId,
                    :title, :memo, 'BANK_API', :extId, :hash,
                    :status, :origTxId, 'AUTO', :confidence,
                    :counterparty, :balanceAfter
                )
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(txId))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("type", txType)
                    .addValue("amount", dto.amount())
                    .addValue("txDate", Date.valueOf(dto.txDate()))
                    .addValue("catId", dbValues.idParam(categoryId))
                    .addValue("accId", dbValues.idParam(accountId))
                    .addValue("title", title)
                    .addValue("memo", memo)
                    .addValue("extId", externalTxId)
                    .addValue("hash", fallbackHash)
                    .addValue("status", txStatus)
                    .addValue("origTxId", dbValues.idParam(originalTxUuid))
                    .addValue("confidence", classification.confidence())
                    .addValue("counterparty", counterparty)
                    .addValue("balanceAfter", dto.balanceAfter())
            );

            jdbc.update(
                """
                INSERT INTO external_transaction_map (
                    id, user_id, bank_connection_id, external_tx_id, transaction_id, raw_payload_hash
                ) VALUES (
                    :id, :uid, :cid, :extId, :txId, :hash
                )
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(UUID.randomUUID()))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("cid", dbValues.idParam(connectionId))
                    .addValue("extId", externalTxId)
                    .addValue("txId", dbValues.idParam(txId))
                    .addValue("hash", fallbackHash)
            );
            inserted++;
        }

        return new SyncIngestResult(inserted, skipped);
    }

    private UUID findUserTransactionByExternalId(UUID userId, UUID connectionId, String externalTxId) {
        List<String> mapped = jdbc.queryForList(
            """
            SELECT m.transaction_id
            FROM external_transaction_map m
            JOIN transactions t ON t.id = m.transaction_id
            WHERE m.user_id = :uid AND m.bank_connection_id = :cid AND m.external_tx_id = :extId
              AND t.user_id = :uid
            """,
            Map.of(
                "uid", dbValues.idParam(userId),
                "cid", dbValues.idParam(connectionId),
                "extId", externalTxId
            ),
            String.class
        );
        if (!mapped.isEmpty()) {
            return DbValues.toUuid(mapped.get(0));
        }
        List<String> direct = jdbc.queryForList(
            """
            SELECT id FROM transactions
            WHERE user_id = :uid AND source_type = 'BANK_API' AND external_tx_id = :extId
            """,
            Map.of("uid", dbValues.idParam(userId), "extId", externalTxId),
            String.class
        );
        return direct.isEmpty() ? null : DbValues.toUuid(direct.get(0));
    }

    private UUID resolveAccountId(UUID userId, UUID connectionId, String externalAccountId) {
        if (externalAccountId != null && !externalAccountId.isBlank()) {
            List<String> matched = jdbc.queryForList(
                """
                SELECT id FROM accounts
                WHERE user_id = :uid AND bank_connection_id = :cid AND external_account_id = :extAccId
                """,
                Map.of(
                    "uid", dbValues.idParam(userId),
                    "cid", dbValues.idParam(connectionId),
                    "extAccId", externalAccountId.trim()
                ),
                String.class
            );
            if (!matched.isEmpty()) {
                return DbValues.toUuid(matched.get(0));
            }
        }
        List<String> fallback = jdbc.queryForList(
            """
            SELECT id FROM accounts
            WHERE user_id = :uid AND bank_connection_id = :cid
            ORDER BY created_at ASC
            """,
            Map.of("uid", dbValues.idParam(userId), "cid", dbValues.idParam(connectionId)),
            String.class
        );
        return fallback.isEmpty() ? null : DbValues.toUuid(fallback.get(0));
    }

    private UUID resolveCategoryId(UUID userId, String txType, String categoryName) {
        if ("TRANSFER".equals(txType)) {
            return null;
        }
        List<String> exact = jdbc.queryForList(
            "SELECT id FROM categories WHERE user_id = :uid AND tx_type = :type AND name = :name",
            Map.of("uid", dbValues.idParam(userId), "type", txType, "name", categoryName),
            String.class
        );
        if (!exact.isEmpty()) {
            return DbValues.toUuid(exact.get(0));
        }
        List<String> fallback = jdbc.queryForList(
            "SELECT id FROM categories WHERE user_id = :uid AND tx_type = :type AND name = '기타'",
            Map.of("uid", dbValues.idParam(userId), "type", txType),
            String.class
        );
        return fallback.isEmpty() ? null : DbValues.toUuid(fallback.get(0));
    }

    public List<SyncLogDto> listLogs(UUID userId, UUID connectionId, String status) {
        StringBuilder sql = new StringBuilder(
            """
            SELECT l.*, bc.bank_name
            FROM sync_logs l
            JOIN bank_connections bc ON bc.id = l.bank_connection_id
            WHERE l.user_id = :uid
            """
        );
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("uid", dbValues.idParam(userId));
        if (connectionId != null) {
            sql.append(" AND l.bank_connection_id = :cid");
            params.addValue("cid", dbValues.idParam(connectionId));
        }
        if (status != null && !status.isBlank() && !"ALL".equals(status)) {
            sql.append(" AND l.status = :st");
            params.addValue("st", status);
        }
        sql.append(" ORDER BY l.started_at DESC");
        return jdbc.query(sql.toString(), params, (rs, i) -> new SyncLogDto(
            DbValues.getUuid(rs, "id"),
            DbValues.getUuid(rs, "bank_connection_id"),
            rs.getString("bank_name"),
            rs.getString("trigger_type"),
            rs.getString("status"),
            rs.getInt("fetched_count"),
            rs.getInt("inserted_count"),
            rs.getInt("skipped_duplicate_count"),
            rs.getString("error_message"),
            DbValues.getInstant(rs, "started_at"),
            DbValues.getInstant(rs, "finished_at"),
            DbValues.getBool(rs, "is_mock")
        ));
    }
}

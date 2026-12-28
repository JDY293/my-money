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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

/**
 * 은행 동기화·외부 거래 수집 서비스 및 Facade.
 * - 카탈로그/연결 관리: {@link BankConnectionService} 위임
 * - OAuth/토큰 갱신/3-Phase Lock: {@link BankOAuthService} 위임
 * - 기존 공개 API 계약, DTO 및 테스트 생성자 시그니처 100% 보존.
 */
@Service
public class BankSyncService {
    private static final Set<String> VALID_TX_STATUSES = Set.of("NORMAL", "CANCELED", "CORRECTED");
    private static final Set<String> VALID_TX_TYPES = Set.of("INCOME", "EXPENSE", "TRANSFER");

    public record SyncIngestResult(int inserted, int skippedDuplicates) {}
    public record OAuthStateRecord(UUID id, UUID userId, String bankCode, String providerCode, String redirectUri) {}
    public record OAuthCallbackResult(UUID connectionId, String bankCode, String bankName, String status, boolean isTestbed) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final List<BankProviderAdapter> adapters;
    private final TransactionCategorizer categorizer;
    private final DbValues dbValues;
    private final BankConnectionService connectionService;
    private final BankOAuthService oauthService;
    private final Set<UUID> runningConnections = ConcurrentHashMap.newKeySet();

    @Autowired
    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        List<BankProviderAdapter> adapters,
        TransactionCategorizer categorizer,
        DbValues dbValues,
        BankConnectionService connectionService,
        BankOAuthService oauthService
    ) {
        this.jdbc = jdbc;
        this.adapters = adapters;
        this.categorizer = categorizer;
        this.dbValues = dbValues;
        this.connectionService = connectionService;
        this.oauthService = oauthService;
    }

    /** 기존 테스트 호환용 8-arg 생성자 */
    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        TransactionCategorizer categorizer,
        DbValues dbValues,
        @Value("${app.bank.token-refresh-before-seconds:300}")
        long tokenRefreshBeforeSeconds,
        PlatformTransactionManager txManager
    ) {
        this(
            jdbc,
            adapters,
            categorizer,
            dbValues,
            new BankConnectionService(jdbc, properties, adapters, tokenCrypto, dbValues),
            new BankOAuthService(jdbc, adapters, tokenCrypto, dbValues, tokenRefreshBeforeSeconds, txManager)
        );
    }

    /** 기존 테스트 호환용 7-arg 생성자 */
    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        TransactionCategorizer categorizer,
        DbValues dbValues,
        long tokenRefreshBeforeSeconds
    ) {
        this(jdbc, properties, adapters, tokenCrypto, categorizer, dbValues, tokenRefreshBeforeSeconds, null);
    }

    /** 기존 테스트 호환용 6-arg 생성자 */
    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        TransactionCategorizer categorizer,
        DbValues dbValues
    ) {
        this(jdbc, properties, adapters, tokenCrypto, categorizer, dbValues, 300L, null);
    }

    // ---- BankConnectionService 위임 ----

    public List<BankCatalogItemDto> listCatalog(UUID userIdOrNull) {
        return connectionService.listCatalog(userIdOrNull);
    }

    public List<BankConnectionDto> listConnections(UUID userId) {
        return connectionService.listConnections(userId);
    }

    public BankConnectionDto connectMock(UUID userId, String bankCode) {
        return connectionService.connectMock(userId, bankCode);
    }

    public BankConnectionDto setAutoSync(UUID userId, UUID connectionId, boolean enabled) {
        return connectionService.setAutoSync(userId, connectionId, enabled);
    }

    public void disconnect(UUID userId, UUID connectionId) {
        connectionService.disconnect(userId, connectionId);
    }

    // ---- BankOAuthService 위임 (별도 Spring Bean 프록시 경계 유지) ----

    public String buildOAuthAuthorizeUrl(UUID userId, String bankCode) {
        return oauthService.buildOAuthAuthorizeUrl(userId, bankCode);
    }

    public OAuthStateRecord consumeOAuthState(String rawState, UUID expectedUserIdOrNull) {
        return oauthService.consumeOAuthState(rawState, expectedUserIdOrNull);
    }

    public OAuthCallbackResult handleOAuthCallback(
        String code,
        String rawState,
        String error,
        UUID authenticatedUserIdOrNull
    ) {
        return oauthService.handleOAuthCallback(code, rawState, error, authenticatedUserIdOrNull);
    }

    public String ensureValidAccessToken(UUID userId, UUID connectionId) {
        return oauthService.ensureValidAccessToken(userId, connectionId);
    }

    public long getTokenRefreshBeforeSeconds() {
        return oauthService.getTokenRefreshBeforeSeconds();
    }

    public void storeEncryptedTokens(UUID userId, UUID connectionId, String accessToken, String refreshToken, Instant expiresAt, String scope) {
        oauthService.storeEncryptedTokens(userId, connectionId, accessToken, refreshToken, expiresAt, scope);
    }

    // ---- 분류 / 해시 유틸 ----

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

    // ---- 동기화 / 외부 거래 수집 핵심 로직 ----

    @Transactional
    public SyncLogDto runManualSync(UUID userId, UUID connectionId) {
        if (!runningConnections.add(connectionId)) {
            throw new ApiException(HttpStatus.CONFLICT, "SYNC_ALREADY_RUNNING", "해당 계좌의 동기화가 이미 진행 중입니다.");
        }
        try {
            BankConnectionDto conn = connectionService.listConnections(userId).stream()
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
                    oauthService.ensureValidAccessToken(userId, connectionId);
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

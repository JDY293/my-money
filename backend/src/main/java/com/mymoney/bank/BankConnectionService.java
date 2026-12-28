package com.mymoney.bank;

import com.mymoney.bank.BankDtos.BankCatalogItemDto;
import com.mymoney.bank.BankDtos.BankConnectionDto;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.AppProperties;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 은행 카탈로그 조회 및 연결 생명주기(Mock 연결, 자동 동기화, 해제) 관리 서비스.
 * - 기존 BankSyncService에서 분리된 Spring Bean (API 계약 및 DB 구조 동일).
 */
@Service
public class BankConnectionService {
    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties properties;
    private final List<BankProviderAdapter> adapters;
    private final TokenCryptoService tokenCrypto;
    private final DbValues dbValues;

    public BankConnectionService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters,
        TokenCryptoService tokenCrypto,
        DbValues dbValues
    ) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.adapters = adapters;
        this.tokenCrypto = tokenCrypto;
        this.dbValues = dbValues;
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
}

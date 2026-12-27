package com.mymoney.bank;

import com.mymoney.bank.BankDtos.BankCatalogItemDto;
import com.mymoney.bank.BankDtos.BankConnectionDto;
import com.mymoney.bank.BankDtos.SyncLogDto;
import com.mymoney.common.ApiException;
import com.mymoney.config.AppProperties;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BankSyncService {
    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties properties;
    private final List<BankProviderAdapter> adapters;

    public BankSyncService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        List<BankProviderAdapter> adapters
    ) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.adapters = adapters;
    }

    public List<BankCatalogItemDto> listCatalog(UUID userIdOrNull) {
        List<BankConnectionDto> conns = userIdOrNull != null ? listConnections(userIdOrNull) : List.of();
        return BankCatalog.ALL.stream().map(b -> {
            BankConnectionDto conn = conns.stream().filter(c -> c.bankCode().equals(b.code())).findFirst().orElse(null);
            if (conn != null) {
                return new BankCatalogItemDto(
                    b.code(), b.name(), b.shortLabel(), b.brandColor(),
                    conn.status(), conn.connectedAccountCount(), conn.id(), conn.lastSyncedAt(),
                    conn.isMock() ? "테스트 연동 (Mock)" : "연동됨"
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
            Map.of("uid", userId),
            (rs, i) -> {
                Timestamp syncTs = rs.getTimestamp("last_synced_at");
                return new BankConnectionDto(
                    rs.getObject("id", UUID.class),
                    rs.getString("bank_code"),
                    rs.getString("bank_name"),
                    rs.getString("status"),
                    rs.getBoolean("auto_sync_enabled"),
                    rs.getInt("acc_count"),
                    syncTs != null ? syncTs.toInstant() : null,
                    rs.getString("last_sync_status"),
                    rs.getInt("last_inserted_count"),
                    rs.getInt("last_skipped_dup_count"),
                    rs.getString("failure_reason"),
                    rs.getBoolean("is_mock")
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
            VALUES (:id, :uid, 'MOCK_DEV_PROVIDER', :code, :name, 'CONNECTED', FALSE, TRUE)
            """,
            new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("uid", userId)
                .addValue("code", bank.code())
                .addValue("name", bank.name())
        );
        return listConnections(userId).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public BankConnectionDto setAutoSync(UUID userId, UUID connectionId, boolean enabled) {
        int updated = jdbc.update(
            "UPDATE bank_connections SET auto_sync_enabled = :enabled, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND user_id = :uid",
            new MapSqlParameterSource().addValue("enabled", enabled).addValue("id", connectionId).addValue("uid", userId)
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "연결 정보를 찾을 수 없습니다.");
        return listConnections(userId).stream().filter(c -> c.id().equals(connectionId)).findFirst().orElseThrow();
    }

    @Transactional
    public void disconnect(UUID userId, UUID connectionId) {
        jdbc.update("DELETE FROM bank_connections WHERE id = :id AND user_id = :uid", Map.of("id", connectionId, "uid", userId));
    }

    @Transactional
    public SyncLogDto runManualSync(UUID userId, UUID connectionId) {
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
                .addValue("id", jobId)
                .addValue("uid", userId)
                .addValue("cid", connectionId)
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
            var rows = adapter.fetchTransactions(userId, conn.bankCode(), LocalDate.now().minusDays(3), LocalDate.now());
            fetched = rows.size();
            status = "SUCCESS";
        }

        Instant finished = Instant.now();
        UUID logId = UUID.randomUUID();
        jdbc.update(
            "UPDATE sync_jobs SET status = :st, finished_at = :fin WHERE id = :id",
            new MapSqlParameterSource()
                .addValue("st", "FAILED".equals(status) ? "FAILED" : "COMPLETED")
                .addValue("fin", Timestamp.from(finished))
                .addValue("id", jobId)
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
                .addValue("id", logId)
                .addValue("uid", userId)
                .addValue("cid", connectionId)
                .addValue("jid", jobId)
                .addValue("st", status)
                .addValue("fetched", fetched)
                .addValue("inserted", inserted)
                .addValue("skipped", skipped)
                .addValue("err", errorMessage)
                .addValue("mock", isMock)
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
                .addValue("cid", connectionId)
                .addValue("uid", userId)
        );

        return new SyncLogDto(logId, connectionId, conn.bankName(), "MANUAL", status, fetched, inserted, skipped, errorMessage, started, finished, isMock);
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
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("uid", userId);
        if (connectionId != null) {
            sql.append(" AND l.bank_connection_id = :cid");
            params.addValue("cid", connectionId);
        }
        if (status != null && !status.isBlank() && !"ALL".equals(status)) {
            sql.append(" AND l.status = :st");
            params.addValue("st", status);
        }
        sql.append(" ORDER BY l.started_at DESC");
        return jdbc.query(sql.toString(), params, (rs, i) -> new SyncLogDto(
            rs.getObject("id", UUID.class),
            rs.getObject("bank_connection_id", UUID.class),
            rs.getString("bank_name"),
            rs.getString("trigger_type"),
            rs.getString("status"),
            rs.getInt("fetched_count"),
            rs.getInt("inserted_count"),
            rs.getInt("skipped_duplicate_count"),
            rs.getString("error_message"),
            rs.getTimestamp("started_at").toInstant(),
            rs.getTimestamp("finished_at").toInstant(),
            rs.getBoolean("is_mock")
        ));
    }
}

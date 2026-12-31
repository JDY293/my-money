package com.mymoney.ledger;

import com.mymoney.bank.BankCatalog;
import com.mymoney.classification.MerchantClassificationService;
import com.mymoney.common.ApiException;
import com.mymoney.common.DbValues;
import com.mymoney.config.AppProperties;
import com.mymoney.ledger.LedgerDtos.*;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {
    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);
    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties properties;
    private final DbValues dbValues;
    private final MerchantClassificationService classificationService;

    public LedgerService(
        NamedParameterJdbcTemplate jdbc,
        AppProperties properties,
        DbValues dbValues,
        MerchantClassificationService classificationService
    ) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.dbValues = dbValues;
        this.classificationService = classificationService;
    }

    // ---- Accounts ----
    public List<AccountDto> listAccounts(UUID userId) {
        List<TransactionDto> txs = listTransactions(userId, null, null, null, null, null, null, null);
        Set<UUID> superseded = supersededTxIds(txs);
        Map<UUID, Long> deltaMap = new HashMap<>();
        for (TransactionDto tx : txs) {
            if (!isEffectiveTx(tx, superseded)) continue;
            if ("INCOME".equals(tx.txType()) && tx.accountId() != null) {
                deltaMap.merge(tx.accountId(), tx.amount(), Long::sum);
            } else if ("EXPENSE".equals(tx.txType()) && tx.accountId() != null) {
                deltaMap.merge(tx.accountId(), -tx.amount(), Long::sum);
            } else if ("TRANSFER".equals(tx.txType())) {
                if (tx.fromAccountId() != null) deltaMap.merge(tx.fromAccountId(), -tx.amount(), Long::sum);
                if (tx.toAccountId() != null) deltaMap.merge(tx.toAccountId(), tx.amount(), Long::sum);
            }
        }
        return jdbc.query(
            """
            SELECT a.*, bc.bank_name
            FROM accounts a
            LEFT JOIN bank_connections bc ON bc.id = a.bank_connection_id
            WHERE a.user_id = :uid
            ORDER BY a.created_at ASC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> {
                UUID id = DbValues.getUuid(rs, "id");
                long init = rs.getLong("initial_balance");
                return new AccountDto(
                    id,
                    rs.getString("name"),
                    rs.getString("account_type"),
                    init,
                    init + deltaMap.getOrDefault(id, 0L),
                    DbValues.getBool(rs, "is_active"),
                    DbValues.getBool(rs, "is_hidden"),
                    DbValues.getUuid(rs, "bank_connection_id"),
                    rs.getString("bank_code"),
                    rs.getString("bank_name"),
                    rs.getString("masked_account_number"),
                    DbValues.getInstant(rs, "last_synced_at"),
                    DbValues.getInstant(rs, "created_at")
                );
            }
        );
    }

    public AccountDto getAccount(UUID userId, UUID accountId) {
        return listAccounts(userId).stream()
            .filter(a -> a.id().equals(accountId))
            .findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "계좌를 찾을 수 없습니다."));
    }

    private static final Set<String> SUPPORTED_ACCOUNT_BANK_CODES = Set.of("KAKAOBANK", "IBK", "WOORI");

    private String normalizeAccountBankCode(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_ACCOUNT_BANK_CODES.contains(normalized)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_BANK_CODE", "지원하지 않는 은행 코드입니다.");
        }
        return normalized;
    }

    private String normalizeAccountNumberField(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACCOUNT_NUMBER", "계좌번호는 최대 64자까지 입력할 수 있습니다.");
        }
        if (!trimmed.matches("[0-9*\\-\\s]+")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACCOUNT_NUMBER", "계좌번호는 숫자, '-', '*'만 입력할 수 있습니다.");
        }
        return trimmed;
    }

    @Transactional
    public AccountDto createAccount(UUID userId, AccountUpsertRequest req) {
        UUID id = UUID.randomUUID();
        String bankCode = normalizeAccountBankCode(req.bankCode());
        String maskedAccountNumber = normalizeAccountNumberField(req.maskedAccountNumber());
        jdbc.update(
            """
            INSERT INTO accounts (id, user_id, name, account_type, initial_balance, bank_code, masked_account_number, is_active)
            VALUES (:id, :uid, :name, :type, :init, :bankCode, :maskedAcc, :isActive)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("name", req.name().trim())
                .addValue("type", req.accountType().trim())
                .addValue("init", req.initialBalance())
                .addValue("bankCode", bankCode)
                .addValue("maskedAcc", maskedAccountNumber)
                .addValue("isActive", dbValues.boolParam(true))
        );
        return getAccount(userId, id);
    }

    @Transactional
    public AccountDto updateAccount(UUID userId, UUID id, AccountUpsertRequest req) {
        String bankCode = normalizeAccountBankCode(req.bankCode());
        String maskedAccountNumber = normalizeAccountNumberField(req.maskedAccountNumber());
        int updated = jdbc.update(
            """
            UPDATE accounts
            SET name = :name, account_type = :type, initial_balance = :init,
                bank_code = :bankCode, masked_account_number = :maskedAcc,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid
            """,
            new MapSqlParameterSource()
                .addValue("name", req.name().trim())
                .addValue("type", req.accountType().trim())
                .addValue("init", req.initialBalance())
                .addValue("bankCode", bankCode)
                .addValue("maskedAcc", maskedAccountNumber)
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "계좌를 찾을 수 없습니다.");
        return getAccount(userId, id);
    }

    @Transactional
    public AccountDto setAccountActive(UUID userId, UUID id, boolean active) {
        int updated = jdbc.update(
            "UPDATE accounts SET is_active = :active, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND user_id = :uid",
            new MapSqlParameterSource()
                .addValue("active", dbValues.boolParam(active))
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "계좌를 찾을 수 없습니다.");
        return getAccount(userId, id);
    }

    @Transactional
    public AccountDto setAccountHidden(UUID userId, UUID id, boolean hidden) {
        int updated = jdbc.update(
            "UPDATE accounts SET is_hidden = :hidden, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND user_id = :uid",
            new MapSqlParameterSource()
                .addValue("hidden", dbValues.boolParam(hidden))
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "계좌를 찾을 수 없습니다.");
        return getAccount(userId, id);
    }

    // ---- Categories ----
    public List<CategoryDto> listCategories(UUID userId) {
        return jdbc.query(
            """
            SELECT c.*, (SELECT COUNT(*) FROM transactions t WHERE t.user_id = :uid AND t.category_id = c.id AND t.deleted_at IS NULL) AS tx_count
            FROM categories c
            WHERE c.user_id = :uid
            ORDER BY c.tx_type ASC, c.created_at ASC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> new CategoryDto(
                DbValues.getUuid(rs, "id"),
                rs.getString("name"),
                rs.getString("tx_type"),
                rs.getString("color"),
                DbValues.getBool(rs, "is_default"),
                rs.getLong("tx_count")
            )
        );
    }

    @Transactional
    public CategoryDto createCategory(UUID userId, CategoryCreateRequest req) {
        UUID id = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO categories (id, user_id, name, tx_type, color, is_default)
            VALUES (:id, :uid, :name, :type, :color, :isDefault)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("name", req.name().trim())
                .addValue("type", req.txType())
                .addValue("color", req.color())
                .addValue("isDefault", dbValues.boolParam(false))
        );
        return new CategoryDto(id, req.name().trim(), req.txType(), req.color(), false, 0);
    }

    @Transactional
    public CategoryDto updateCategory(UUID userId, UUID id, CategoryUpdateRequest req) {
        int updated = jdbc.update(
            "UPDATE categories SET name = :name, color = :color WHERE id = :id AND user_id = :uid",
            new MapSqlParameterSource()
                .addValue("name", req.name().trim())
                .addValue("color", req.color())
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "CATEGORY_NOT_FOUND", "카테고리를 찾을 수 없습니다.");
        return listCategories(userId).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public void deleteCategory(UUID userId, UUID id) {
        jdbc.update("DELETE FROM categories WHERE id = :id AND user_id = :uid", Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId)));
    }

    // ---- Transactions ----
    public List<TransactionDto> listTransactions(
        UUID userId,
        String yearMonth,
        LocalDate from,
        LocalDate to,
        String txType,
        UUID categoryId,
        UUID accountId,
        String query
    ) {
        StringBuilder sql = new StringBuilder("SELECT * FROM transactions WHERE user_id = :uid AND deleted_at IS NULL");
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("uid", dbValues.idParam(userId));

        if (from == null && to == null && yearMonth != null && yearMonth.matches("\\d{4}-\\d{2}")) {
            YearMonth ym = YearMonth.parse(yearMonth);
            sql.append(" AND tx_date >= :ymStart AND tx_date <= :ymEnd");
            params.addValue("ymStart", Date.valueOf(ym.atDay(1)));
            params.addValue("ymEnd", Date.valueOf(ym.atEndOfMonth()));
        }
        if (from != null) {
            sql.append(" AND tx_date >= :from");
            params.addValue("from", Date.valueOf(from));
        }
        if (to != null) {
            sql.append(" AND tx_date <= :to");
            params.addValue("to", Date.valueOf(to));
        }
        if (txType != null && !txType.isBlank() && !"ALL".equals(txType)) {
            sql.append(" AND tx_type = :txType");
            params.addValue("txType", txType);
        }
        if (categoryId != null) {
            sql.append(" AND category_id = :categoryId");
            params.addValue("categoryId", dbValues.idParam(categoryId));
        }
        if (accountId != null) {
            sql.append(" AND (account_id = :accountId OR from_account_id = :accountId OR to_account_id = :accountId)");
            params.addValue("accountId", dbValues.idParam(accountId));
        }
        if (query != null && !query.isBlank()) {
            sql.append(" AND (LOWER(title) LIKE :q OR LOWER(memo) LIKE :q)");
            params.addValue("q", "%" + query.trim().toLowerCase() + "%");
        }
        sql.append(" ORDER BY tx_date DESC, created_at DESC");
        return jdbc.query(sql.toString(), params, this::mapTx);
    }

    public TransactionDto getTransaction(UUID userId, UUID id) {
        List<TransactionDto> list = jdbc.query(
            "SELECT * FROM transactions WHERE id = :id AND user_id = :uid AND deleted_at IS NULL",
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId)),
            this::mapTx
        );
        if (list.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "TX_NOT_FOUND", "거래를 찾을 수 없습니다.");
        return list.get(0);
    }

    @Transactional
    public TransactionDto createTransaction(UUID userId, TransactionCreateRequest req) {
        validateOwnershipAndTransfer(userId, req.txType(), req.accountId(), req.fromAccountId(), req.toAccountId(), req.categoryId());
        UUID id = UUID.randomUUID();
        String source = req.sourceType() != null && !req.sourceType().isBlank() ? req.sourceType() : "MANUAL";
        jdbc.update(
            """
            INSERT INTO transactions (
                id, user_id, tx_type, amount, tx_date, category_id,
                account_id, from_account_id, to_account_id, title, memo,
                source_type, external_tx_id, import_hash
            ) VALUES (
                :id, :uid, :txType, :amount, :txDate, :categoryId,
                :accountId, :fromAccountId, :toAccountId, :title, :memo,
                :sourceType, :externalTxId, :importHash
            )
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("txType", req.txType())
                .addValue("amount", req.amount())
                .addValue("txDate", Date.valueOf(req.txDate()))
                .addValue("categoryId", "TRANSFER".equals(req.txType()) ? null : dbValues.idParam(req.categoryId()))
                .addValue("accountId", "TRANSFER".equals(req.txType()) ? null : dbValues.idParam(req.accountId()))
                .addValue("fromAccountId", "TRANSFER".equals(req.txType()) ? dbValues.idParam(req.fromAccountId()) : null)
                .addValue("toAccountId", "TRANSFER".equals(req.txType()) ? dbValues.idParam(req.toAccountId()) : null)
                .addValue("title", req.title() != null ? req.title().trim() : "")
                .addValue("memo", req.memo() != null ? req.memo().trim() : "")
                .addValue("sourceType", source)
                .addValue("externalTxId", req.externalTxId())
                .addValue("importHash", req.importHash())
        );
        return getTransaction(userId, id);
    }

    @Transactional
    public TransactionDto updateTransaction(UUID userId, UUID id, TransactionUpdateRequest req) {
        TransactionDto existing = getTransaction(userId, id);
        String nextType = req.txType() != null ? req.txType() : existing.txType();
        UUID nextAcc = "TRANSFER".equals(nextType) ? null : (req.accountId() != null ? req.accountId() : existing.accountId());
        UUID nextFrom = "TRANSFER".equals(nextType) ? (req.fromAccountId() != null ? req.fromAccountId() : existing.fromAccountId()) : null;
        UUID nextTo = "TRANSFER".equals(nextType) ? (req.toAccountId() != null ? req.toAccountId() : existing.toAccountId()) : null;
        UUID nextCat = "TRANSFER".equals(nextType) ? null : (req.categoryId() != null ? req.categoryId() : existing.categoryId());
        validateOwnershipAndTransfer(userId, nextType, nextAcc, nextFrom, nextTo, nextCat);

        boolean categoryChanged = req.categoryId() != null && !req.categoryId().equals(existing.categoryId());
        String nextCatSource = categoryChanged ? "USER" : existing.categorySource();
        int nextCatConfidence = categoryChanged ? 100 : existing.categoryConfidence();
        String nextTitle = req.title() != null ? req.title().trim() : existing.title();

        // Strictly preserves source_type, external_tx_id, import_hash!
        // User category edits mark category_source = 'USER' so future syncs never overwrite them.
        jdbc.update(
            """
            UPDATE transactions
            SET tx_type = :txType, amount = :amount, tx_date = :txDate,
                category_id = :categoryId, account_id = :accountId,
                from_account_id = :fromAccountId, to_account_id = :toAccountId,
                title = :title, memo = :memo,
                category_source = :catSource, category_confidence = :catConf,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid
            """,
            new MapSqlParameterSource()
                .addValue("txType", nextType)
                .addValue("amount", req.amount() != null ? req.amount() : existing.amount())
                .addValue("txDate", Date.valueOf(req.txDate() != null ? req.txDate() : existing.txDate()))
                .addValue("categoryId", dbValues.idParam(nextCat))
                .addValue("accountId", dbValues.idParam(nextAcc))
                .addValue("fromAccountId", dbValues.idParam(nextFrom))
                .addValue("toAccountId", dbValues.idParam(nextTo))
                .addValue("title", nextTitle)
                .addValue("memo", req.memo() != null ? req.memo().trim() : existing.memo())
                .addValue("catSource", nextCatSource)
                .addValue("catConf", nextCatConfidence)
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );

        // Learn USER-priority merchant rule when user edits category on INCOME/EXPENSE
        // ONLY when transfer_detected is explicitly FALSE (0).
        // Both TRUE (confirmed transfer) and NULL (unknown) MUST NOT pollute merchant_classification_rules.
        if (categoryChanged && nextCat != null && ("INCOME".equals(nextType) || "EXPENSE".equals(nextType))) {
            try {
                List<Map<String, Object>> metaRows = jdbc.queryForList(
                    "SELECT counterparty_name, transfer_detected FROM transactions WHERE id = :id AND user_id = :uid",
                    Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId))
                );
                boolean isConfirmedNonTransfer = false;
                String cp = nextTitle;
                if (!metaRows.isEmpty()) {
                    Map<String, Object> row = metaRows.get(0);
                    Object td = row.get("transfer_detected");
                    if (td instanceof Boolean b) {
                        isConfirmedNonTransfer = !b;
                    } else if (td instanceof Number n) {
                        isConfirmedNonTransfer = n.intValue() == 0;
                    }
                    Object rawCp = row.get("counterparty_name");
                    if (rawCp != null && !rawCp.toString().isBlank()) {
                        cp = rawCp.toString();
                    }
                }
                if (isConfirmedNonTransfer) {
                    classificationService.learnFromUserUpdate(userId, nextType, cp, nextTitle, nextCat);
                }
            } catch (Exception ex) {
                // Learning runs in REQUIRES_NEW so failures never abort or roll back the transaction edit.
                log.warn("Merchant rule learning failed after transaction update txId={} error={}", id, ex.getClass().getSimpleName());
            }
        }
        return getTransaction(userId, id);
    }

    /**
     * 일반 거래 삭제: 영구 삭제하지 않고 휴지통으로 이동한다 (deleted_at 기록).
     * 계좌 연결(account_id), 금액, 유형, 결제수단 스냅샷, 외부 ID 등 모든 필드를 보존한다.
     */
    @Transactional
    public void deleteTransaction(UUID userId, UUID id) {
        int updated = jdbc.update(
            """
            UPDATE transactions
            SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid AND deleted_at IS NULL
            """,
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "TX_NOT_FOUND", "거래를 찾을 수 없습니다.");
    }

    public List<TransactionDto> listTrashedTransactions(UUID userId) {
        return jdbc.query(
            """
            SELECT * FROM transactions
            WHERE user_id = :uid AND deleted_at IS NOT NULL
            ORDER BY deleted_at DESC, created_at DESC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            this::mapTx
        );
    }

    @Transactional
    public TransactionDto restoreTransaction(UUID userId, UUID id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, deleted_at FROM transactions WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId))
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "TX_NOT_FOUND", "복구할 거래를 찾을 수 없습니다.");
        }
        if (rows.get(0).get("deleted_at") == null) {
            throw new ApiException(HttpStatus.CONFLICT, "TX_ALREADY_ACTIVE", "이미 복구된 거래입니다.");
        }
        int updated = jdbc.update(
            """
            UPDATE transactions
            SET deleted_at = NULL, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid AND deleted_at IS NOT NULL
            """,
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId))
        );
        if (updated == 0) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "TX_RESTORE_CONFLICT",
                "동시 요청으로 인해 이미 복구되었거나 영구 삭제된 거래입니다."
            );
        }
        return getTransaction(userId, id);
    }

    /**
     * 휴지통 내 거래에 한해서만 영구 삭제를 허용한다.
     * 활성(미삭제) 거래를 실수로 영구 삭제할 수 없다.
     * 삭제 전 동일 사용자의 다른 거래가 참조 중인 original_tx_id를 NULL로 해제한다.
     */
    @Transactional
    public void permanentlyDeleteTransaction(UUID userId, UUID id) {
        Map<String, Object> params = Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId));
        Integer trashExists = jdbc.queryForObject(
            "SELECT COUNT(*) FROM transactions WHERE id = :id AND user_id = :uid AND deleted_at IS NOT NULL",
            params,
            Integer.class
        );
        if (trashExists == null || trashExists == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "TRASH_TX_NOT_FOUND", "휴지통에서 영구 삭제할 거래를 찾을 수 없습니다.");
        }
        jdbc.update(
            "UPDATE transactions SET original_tx_id = NULL WHERE user_id = :uid AND original_tx_id = :id",
            params
        );
        int deleted = jdbc.update(
            "DELETE FROM transactions WHERE id = :id AND user_id = :uid AND deleted_at IS NOT NULL",
            params
        );
        if (deleted == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "TRASH_TX_NOT_FOUND", "휴지통에서 영구 삭제할 거래를 찾을 수 없습니다.");
        }
    }

    /**
     * 미연결 거래(account_id IS NULL)를 사용자의 기존 계좌에 수동 연결한다.
     * - 거래의 account_id(및 updated_at)만 변경하며 금액/유형/날짜/외부ID/결제수단 스냅샷은 보존한다.
     * - 휴지통 거래, 이체(TRANSFER), 이미 연결된 거래, 타 사용자 계좌는 차단한다.
     */
    @Transactional
    public TransactionDto linkTransactionAccount(UUID userId, UUID txId, UUID accountId) {
        if (accountId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ACCOUNT_REQUIRED", "연결할 계좌를 선택해 주세요.");
        }
        TransactionDto tx = getTransaction(userId, txId);
        if ("TRANSFER".equals(tx.txType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LINK_TX_TYPE", "이체 거래는 단일 계좌 연결 대상이 아닙니다.");
        }
        if (tx.accountId() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_LINKED", "이미 계좌가 연결된 거래입니다.");
        }
        Long ownedAccount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM accounts WHERE id = :accId AND user_id = :uid",
            Map.of("accId", dbValues.idParam(accountId), "uid", dbValues.idParam(userId)),
            Long.class
        );
        if (ownedAccount == null || ownedAccount == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "연결할 계좌를 찾을 수 없습니다.");
        }
        int updated = jdbc.update(
            """
            UPDATE transactions
            SET account_id = :accId, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid AND deleted_at IS NULL AND account_id IS NULL
            """,
            new MapSqlParameterSource()
                .addValue("accId", dbValues.idParam(accountId))
                .addValue("id", dbValues.idParam(txId))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_LINKED", "이미 계좌가 연결되었거나 삭제된 거래입니다.");
        }
        return getTransaction(userId, txId);
    }

    /**
     * 취소·정정 거래와 연결할 수 있는 원거래 후보 목록을 추천한다 (자동 연결하지 않음).
     * - 동일 사용자, 동일 tx_type, 전후 14일 범위, 미취소, 미대체, 순환 참조 제외.
     */
    public List<TransactionDto> listOriginalCandidates(UUID userId, UUID txId) {
        TransactionDto target = getTransaction(userId, txId);
        if (!"CANCELED".equals(target.txStatus()) && !"CORRECTED".equals(target.txStatus())) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_LINK_STATUS",
                "취소(CANCELED) 또는 정정(CORRECTED) 거래만 원거래 후보를 조회할 수 있습니다."
            );
        }
        LocalDate from = target.txDate().minusDays(14);
        LocalDate to = target.txDate().plusDays(14);
        List<TransactionDto> allUserTxs = listTransactions(userId, null, null, null, null, null, null, null);
        Set<UUID> superseded = supersededTxIds(allUserTxs);
        Map<UUID, UUID> parentMap = new HashMap<>();
        for (TransactionDto t : allUserTxs) {
            if (t.originalTxId() != null) {
                parentMap.put(t.id(), t.originalTxId());
            }
        }
        return allUserTxs.stream()
            .filter(t -> !t.id().equals(target.id()))
            .filter(t -> isEligibleOriginalTypeAndAmount(target.txStatus(), target.txType(), target.amount(), t.txType(), t.amount()))
            .filter(t -> !"CANCELED".equals(t.txStatus()))
            .filter(t -> !superseded.contains(t.id()))
            .filter(t -> !t.txDate().isBefore(from) && !t.txDate().isAfter(to))
            .filter(t -> !wouldCreateCycle(target.id(), t.id(), parentMap))
            .sorted(Comparator
                .comparingLong((TransactionDto t) -> Math.abs(t.amount() - target.amount()))
                .thenComparingLong(t -> Math.abs(java.time.temporal.ChronoUnit.DAYS.between(t.txDate(), target.txDate()))))
            .limit(20)
            .toList();
    }

    /**
     * 취소·정정 거래를 원거래와 연결한다 (이력 보존형: 원거래를 수정·삭제하지 않음).
     * - 두 행을 정렬된 UUID 순서로 FOR UPDATE 잠금하여 교착 없이 동시 연결을 직렬화한다.
     * - H2 / PostgreSQL / Oracle 공통 호환.
     */
    @Transactional
    public TransactionDto linkOriginalTransaction(UUID userId, UUID txId, UUID originalTxId) {
        if (originalTxId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ORIGINAL_TX_REQUIRED", "연결할 원거래 ID가 필요합니다.");
        }
        if (txId.equals(originalTxId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_LINK_NOT_ALLOWED", "자기 자신을 원거래로 연결할 수 없습니다.");
        }

        // Deterministic lock order prevents deadlocks across concurrent requests
        UUID first = txId.toString().compareTo(originalTxId.toString()) <= 0 ? txId : originalTxId;
        UUID second = first.equals(txId) ? originalTxId : txId;
        Map<String, Object> firstRow = lockUserTransactionForUpdate(userId, first);
        Map<String, Object> secondRow = lockUserTransactionForUpdate(userId, second);

        Map<String, Object> targetRow = first.equals(txId) ? firstRow : secondRow;
        Map<String, Object> originalRow = first.equals(originalTxId) ? firstRow : secondRow;

        if (targetRow == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "TX_NOT_FOUND", "연결할 거래를 찾을 수 없습니다.");
        }
        if (originalRow == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORIGINAL_TX_NOT_FOUND", "원거래를 찾을 수 없거나 접근 권한이 없습니다.");
        }

        String targetStatus = (String) targetRow.get("tx_status");
        if (!"CANCELED".equals(targetStatus) && !"CORRECTED".equals(targetStatus)) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_LINK_STATUS",
                "취소(CANCELED) 또는 정정(CORRECTED) 거래만 원거래에 연결할 수 있습니다."
            );
        }
        if (targetRow.get("original_tx_id") != null) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "ALREADY_LINKED",
                "이미 원거래와 연결된 거래입니다. 먼저 연결을 해제해 주세요."
            );
        }

        String originalStatus = (String) originalRow.get("tx_status");
        if ("CANCELED".equals(originalStatus)) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_ORIGINAL_STATUS",
                "취소된 거래는 원거래로 연결할 수 없습니다."
            );
        }

        Integer existingChildCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM transactions WHERE user_id = :uid AND original_tx_id = :origId AND deleted_at IS NULL",
            Map.of("uid", dbValues.idParam(userId), "origId", dbValues.idParam(originalTxId)),
            Integer.class
        );
        if (existingChildCount != null && existingChildCount > 0) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "ORIGINAL_ALREADY_SUPERSEDED",
                "이미 다른 취소·정정 거래와 연결된 원거래입니다."
            );
        }

        String targetType = (String) targetRow.get("tx_type");
        long targetAmount = ((Number) targetRow.get("amount")).longValue();
        String originalType = (String) originalRow.get("tx_type");
        long originalAmount = ((Number) originalRow.get("amount")).longValue();
        if (!isEligibleOriginalTypeAndAmount(targetStatus, targetType, targetAmount, originalType, originalAmount)) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_ORIGINAL_TYPE_OR_AMOUNT",
                "다른 유형의 원거래 연결은 전액 취소(CANCELED) 거래에서 금액이 일치할 때만 가능합니다."
            );
        }

        // Prevent circular reference chains (e.g. A -> B -> A)
        if (hasAncestor(userId, originalTxId, txId)) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "CIRCULAR_LINK_DETECTED",
                "순환 참조가 발생하는 원거래 연결은 허용되지 않습니다."
            );
        }

        int updated = jdbc.update(
            """
            UPDATE transactions
            SET original_tx_id = :origId, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid AND original_tx_id IS NULL
            """,
            new MapSqlParameterSource()
                .addValue("origId", dbValues.idParam(originalTxId))
                .addValue("id", dbValues.idParam(txId))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_LINKED", "이미 다른 요청에 의해 연결된 거래입니다.");
        }
        return getTransaction(userId, txId);
    }

    /**
     * 취소·정정 거래와 원거래의 연결만 해제한다 (거래 자체는 보존).
     */
    @Transactional
    public TransactionDto unlinkOriginalTransaction(UUID userId, UUID txId) {
        getTransaction(userId, txId);
        jdbc.update(
            """
            UPDATE transactions
            SET original_tx_id = NULL, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid
            """,
            Map.of("id", dbValues.idParam(txId), "uid", dbValues.idParam(userId))
        );
        return getTransaction(userId, txId);
    }

    private Map<String, Object> lockUserTransactionForUpdate(UUID userId, UUID txId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT id, user_id, tx_type, amount, tx_status, original_tx_id
            FROM transactions
            WHERE id = :id AND user_id = :uid AND deleted_at IS NULL
            FOR UPDATE
            """,
            Map.of("id", dbValues.idParam(txId), "uid", dbValues.idParam(userId))
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    private boolean hasAncestor(UUID userId, UUID startId, UUID targetAncestorId) {
        UUID current = startId;
        Set<UUID> visited = new HashSet<>();
        int steps = 0;
        while (current != null && steps < 64 && visited.add(current)) {
            if (current.equals(targetAncestorId)) {
                return true;
            }
            List<String> parents = jdbc.queryForList(
                "SELECT original_tx_id FROM transactions WHERE id = :id AND user_id = :uid AND deleted_at IS NULL",
                Map.of("id", dbValues.idParam(current), "uid", dbValues.idParam(userId)),
                String.class
            );
            current = (parents.isEmpty() || parents.get(0) == null) ? null : DbValues.toUuid(parents.get(0));
            steps++;
        }
        return false;
    }

    private boolean wouldCreateCycle(UUID childId, UUID candidateOriginalId, Map<UUID, UUID> parentMap) {
        UUID current = candidateOriginalId;
        Set<UUID> visited = new HashSet<>();
        int steps = 0;
        while (current != null && steps < 64 && visited.add(current)) {
            if (current.equals(childId)) {
                return true;
            }
            current = parentMap.get(current);
            steps++;
        }
        return false;
    }

    @Transactional
    public ImportCommitResultDto commitImport(UUID userId, List<ImportCandidateDto> rows) {
        Set<String> existing = new HashSet<>(jdbc.queryForList(
            "SELECT import_hash FROM transactions WHERE user_id = :uid AND import_hash IS NOT NULL",
            Map.of("uid", dbValues.idParam(userId)),
            String.class
        ));
        int inserted = 0;
        int skipped = 0;
        for (ImportCandidateDto r : rows) {
            if (!r.selected()) continue;
            if (r.importHash() != null && existing.contains(r.importHash())) {
                skipped++;
                continue;
            }
            createTransaction(userId, new TransactionCreateRequest(
                r.txType(), r.amount(), r.txDate(), r.categoryId(), r.accountId(),
                null, null, r.title(), r.memo(), "MANUAL", null, r.importHash()
            ));
            if (r.importHash() != null) existing.add(r.importHash());
            inserted++;
        }
        return new ImportCommitResultDto(inserted, skipped);
    }

    public String exportCsv(UUID userId, String yearMonth, LocalDate from, LocalDate to, String txType, UUID categoryId, UUID accountId, String query) {
        List<TransactionDto> txs = listTransactions(userId, yearMonth, from, to, txType, categoryId, accountId, query);
        Map<UUID, String> catMap = listCategories(userId).stream().collect(Collectors.toMap(CategoryDto::id, CategoryDto::name));
        Map<UUID, String> accMap = listAccounts(userId).stream().collect(Collectors.toMap(AccountDto::id, AccountDto::name));
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("\"날짜\",\"유형\",\"카테고리\",\"거래내용\",\"금액\",\"계좌/출금계좌\",\"입금계좌\",\"메모\",\"출처\"\r\n");
        for (TransactionDto t : txs) {
            String typeLabel = "INCOME".equals(t.txType()) ? "수입" : "EXPENSE".equals(t.txType()) ? "지출" : "이체";
            String cat = t.categoryId() != null ? catMap.getOrDefault(t.categoryId(), "미분류") : "";
            String acc = "TRANSFER".equals(t.txType()) ? accMap.getOrDefault(t.fromAccountId(), "") : accMap.getOrDefault(t.accountId(), "");
            String toAcc = "TRANSFER".equals(t.txType()) ? accMap.getOrDefault(t.toAccountId(), "") : "";
            sb.append(csvCell(t.txDate())).append(',')
                .append(csvCell(typeLabel)).append(',')
                .append(csvCell(cat)).append(',')
                .append(csvCell(t.title())).append(',')
                .append(csvCell(t.amount())).append(',')
                .append(csvCell(acc)).append(',')
                .append(csvCell(toAcc)).append(',')
                .append(csvCell(t.memo())).append(',')
                .append(csvCell(t.sourceType())).append("\r\n");
        }
        return sb.toString();
    }

    // ---- Budgets ----
    public BudgetDto getMonthBudget(UUID userId, String yearMonth) {
        return getMonthBudget(userId, yearMonth, loadSupersededTxIds(userId));
    }

    private BudgetDto getMonthBudget(UUID userId, String yearMonth, Set<UUID> superseded) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, amount FROM budgets WHERE user_id = :uid AND year_month = :ym AND category_id IS NULL",
            new MapSqlParameterSource().addValue("uid", dbValues.idParam(userId)).addValue("ym", yearMonth)
        );
        if (rows.isEmpty()) return null;
        long amount = ((Number) rows.get(0).get("amount")).longValue();
        List<TransactionDto> monthTxs = listTransactions(userId, yearMonth, null, null, null, null, null, null);
        Set<UUID> activeAccountIds = listAccounts(userId).stream()
            .filter(AccountDto::isActive)
            .map(AccountDto::id)
            .collect(Collectors.toSet());
        Set<UUID> internalTransferExpenseIds = findInternalTransferExpenseIds(monthTxs, superseded, activeAccountIds);
        long spent = monthTxs.stream()
            .filter(t -> isEffectiveTx(t, superseded)
                && "EXPENSE".equals(t.txType())
                && !internalTransferExpenseIds.contains(t.id()))
            .mapToLong(TransactionDto::amount)
            .sum();
        int rate = amount > 0 ? (int) Math.round((spent * 100.0) / amount) : 0;
        return new BudgetDto(DbValues.toUuid(rows.get(0).get("id")), yearMonth, null, amount, spent, amount - spent, rate);
    }

    record InternalTransferPairIds(Set<UUID> expenseIds, Set<UUID> incomeIds) {}

    /**
     * Conservatively identifies unambiguous 1-to-1 internal transfers between two different
     * active accounts owned by the same user (same date, exact same amount, unique pair,
     * and not an explicit card payment). Never modifies stored transaction rows.
     */
    static InternalTransferPairIds findInternalTransferPairIds(
        List<TransactionDto> monthTxs,
        Set<UUID> superseded,
        Set<UUID> activeAccountIds
    ) {
        if (activeAccountIds == null || activeAccountIds.size() < 2) {
            return new InternalTransferPairIds(Set.of(), Set.of());
        }
        Map<String, List<TransactionDto>> incomeByKey = new HashMap<>();
        Map<String, List<TransactionDto>> expenseByKey = new HashMap<>();
        for (TransactionDto tx : monthTxs) {
            if (!isEffectiveTxStatic(tx, superseded)) continue;
            if (tx.accountId() == null || !activeAccountIds.contains(tx.accountId())) continue;
            String key = tx.txDate() + "|" + tx.amount();
            if ("INCOME".equals(tx.txType())) {
                incomeByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(tx);
            } else if ("EXPENSE".equals(tx.txType())) {
                expenseByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(tx);
            }
        }
        if (incomeByKey.isEmpty() || expenseByKey.isEmpty()) {
            return new InternalTransferPairIds(Set.of(), Set.of());
        }
        Set<UUID> excludedExpenseIds = new HashSet<>();
        Set<UUID> excludedIncomeIds = new HashSet<>();
        for (Map.Entry<String, List<TransactionDto>> entry : expenseByKey.entrySet()) {
            List<TransactionDto> expenses = entry.getValue();
            List<TransactionDto> incomes = incomeByKey.get(entry.getKey());
            if (incomes == null) continue;
            // Strict bidirectional uniqueness: if multiple EXPENSE or INCOME rows share the same
            // (date, amount), treat as ambiguous and do NOT arbitrarily pick one to exclude.
            if (expenses.size() != 1 || incomes.size() != 1) continue;
            TransactionDto exp = expenses.get(0);
            TransactionDto inc = incomes.get(0);
            if (exp.accountId().equals(inc.accountId())) continue;
            if (looksLikeExternalCardExpense(exp)) continue;
            excludedExpenseIds.add(exp.id());
            excludedIncomeIds.add(inc.id());
        }
        return new InternalTransferPairIds(excludedExpenseIds, excludedIncomeIds);
    }

    static Set<UUID> findInternalTransferExpenseIds(
        List<TransactionDto> monthTxs,
        Set<UUID> superseded,
        Set<UUID> activeAccountIds
    ) {
        return findInternalTransferPairIds(monthTxs, superseded, activeAccountIds).expenseIds();
    }

    /**
     * Monthly expected usage rate = monthExpense / monthIncome * 100.
     * - Returns 0 when income <= 0 (safe division guard).
     * - Allows values > 100 when expense exceeds income.
     */
    static int computeExpectedUsageRate(long expense, long income) {
        if (income <= 0) return 0;
        return (int) Math.round((expense * 100.0) / income);
    }

    private static boolean looksLikeExternalCardExpense(TransactionDto tx) {
        String combined = ((tx.title() == null ? "" : tx.title()) + " " + (tx.memo() == null ? "" : tx.memo()));
        return combined.contains("카드 결제")
            || combined.contains("체크카드")
            || combined.contains("신용카드")
            || combined.contains("카드 승인");
    }

    private static boolean isEffectiveTxStatic(TransactionDto tx, Set<UUID> superseded) {
        return tx != null
            && !"CANCELED".equals(tx.txStatus())
            && !superseded.contains(tx.id());
    }

    private static int computeCappedRate(long current, long target) {
        if (target <= 0) return 0;
        long raw = Math.round((current * 100.0) / target);
        return (int) Math.max(0L, Math.min(100L, raw));
    }

    @Transactional
    public BudgetDto saveMonthBudget(UUID userId, BudgetUpsertRequest req) {
        BudgetDto existing = getMonthBudget(userId, req.yearMonth());
        if (existing != null) {
            jdbc.update(
                "UPDATE budgets SET amount = :amount, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND user_id = :uid",
                new MapSqlParameterSource()
                    .addValue("amount", req.amount())
                    .addValue("id", dbValues.idParam(existing.id()))
                    .addValue("uid", dbValues.idParam(userId))
            );
        } else {
            jdbc.update(
                "INSERT INTO budgets (id, user_id, year_month, category_id, amount) VALUES (:id, :uid, :ym, NULL, :amount)",
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(UUID.randomUUID()))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("ym", req.yearMonth())
                    .addValue("amount", req.amount())
            );
        }
        return getMonthBudget(userId, req.yearMonth());
    }

    // ---- Recurring ----
    public List<RecurringRuleDto> listRecurringRules(UUID userId) {
        return jdbc.query(
            "SELECT * FROM recurring_rules WHERE user_id = :uid ORDER BY created_at DESC",
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> {
                Date end = rs.getDate("end_date");
                return new RecurringRuleDto(
                    DbValues.getUuid(rs, "id"),
                    rs.getString("tx_type"),
                    rs.getString("title"),
                    rs.getLong("amount"),
                    DbValues.getUuid(rs, "category_id"),
                    DbValues.getUuid(rs, "account_id"),
                    rs.getString("frequency"),
                    rs.getDate("start_date").toLocalDate(),
                    end != null ? end.toLocalDate() : null,
                    rs.getDate("next_date").toLocalDate(),
                    DbValues.getBool(rs, "is_active")
                );
            }
        );
    }

    public List<RecurringOccurrenceDto> listDueOccurrences(UUID userId) {
        return jdbc.query(
            """
            SELECT o.*, r.title, r.tx_type, r.amount
            FROM recurring_occurrences o
            JOIN recurring_rules r ON r.id = o.recurring_rule_id
            WHERE o.user_id = :uid AND o.status = 'PENDING'
            ORDER BY o.scheduled_date ASC
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> new RecurringOccurrenceDto(
                DbValues.getUuid(rs, "id"),
                DbValues.getUuid(rs, "recurring_rule_id"),
                rs.getString("title"),
                rs.getString("tx_type"),
                rs.getLong("amount"),
                rs.getDate("scheduled_date").toLocalDate(),
                rs.getString("status"),
                DbValues.getUuid(rs, "transaction_id")
            )
        );
    }

    @Transactional
    public RecurringRuleDto createRecurringRule(UUID userId, RecurringRuleCreateRequest req) {
        UUID id = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO recurring_rules (id, user_id, tx_type, title, amount, category_id, account_id, frequency, start_date, end_date, next_date, is_active)
            VALUES (:id, :uid, :txType, :title, :amount, :categoryId, :accountId, :freq, :start, :end, :start, :isActive)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("txType", req.txType())
                .addValue("title", req.title().trim())
                .addValue("amount", req.amount())
                .addValue("categoryId", dbValues.idParam(req.categoryId()))
                .addValue("accountId", dbValues.idParam(req.accountId()))
                .addValue("freq", req.frequency())
                .addValue("start", Date.valueOf(req.startDate()))
                .addValue("end", req.endDate() != null ? Date.valueOf(req.endDate()) : null)
                .addValue("isActive", dbValues.boolParam(true))
        );
        if (!req.startDate().isAfter(LocalDate.now())) {
            jdbc.update(
                """
                INSERT INTO recurring_occurrences (id, user_id, recurring_rule_id, scheduled_date, status)
                VALUES (:id, :uid, :rid, :date, 'PENDING')
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(UUID.randomUUID()))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("rid", dbValues.idParam(id))
                    .addValue("date", Date.valueOf(req.startDate()))
            );
        }
        return listRecurringRules(userId).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public RecurringRuleDto setRecurringRuleActive(UUID userId, UUID id, boolean active) {
        int updated = jdbc.update(
            "UPDATE recurring_rules SET is_active = :active WHERE id = :id AND user_id = :uid",
            new MapSqlParameterSource()
                .addValue("active", dbValues.boolParam(active))
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "RULE_NOT_FOUND", "반복 규칙을 찾을 수 없습니다.");
        return listRecurringRules(userId).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public void deleteRecurringRule(UUID userId, UUID id) {
        jdbc.update("DELETE FROM recurring_rules WHERE id = :id AND user_id = :uid", Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId)));
    }

    @Transactional
    public TransactionDto confirmOccurrence(UUID userId, UUID occurrenceId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT o.id, o.recurring_rule_id, o.scheduled_date, o.status,
                   r.tx_type, r.title, r.amount, r.category_id, r.account_id, r.frequency
            FROM recurring_occurrences o
            JOIN recurring_rules r ON r.id = o.recurring_rule_id
            WHERE o.id = :id AND o.user_id = :uid
            """,
            new MapSqlParameterSource().addValue("id", dbValues.idParam(occurrenceId)).addValue("uid", dbValues.idParam(userId))
        );
        if (rows.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "OCC_NOT_FOUND", "예정 거래를 찾을 수 없습니다.");
        Map<String, Object> row = rows.get(0);
        if (!"PENDING".equals(row.get("status"))) {
            throw new ApiException(HttpStatus.CONFLICT, "OCC_ALREADY_PROCESSED", "이미 처리된 예정 거래입니다.");
        }
        LocalDate date = ((Date) row.get("scheduled_date")).toLocalDate();
        TransactionDto tx = createTransaction(userId, new TransactionCreateRequest(
            (String) row.get("tx_type"),
            ((Number) row.get("amount")).longValue(),
            date,
            DbValues.toUuid(row.get("category_id")),
            DbValues.toUuid(row.get("account_id")),
            null, null,
            (String) row.get("title"),
            "반복 거래 반영",
            "RECURRING",
            null,
            null
        ));
        jdbc.update(
            "UPDATE recurring_occurrences SET status = 'CONFIRMED', transaction_id = :txId WHERE id = :id AND user_id = :uid",
            new MapSqlParameterSource()
                .addValue("txId", dbValues.idParam(tx.id()))
                .addValue("id", dbValues.idParam(occurrenceId))
                .addValue("uid", dbValues.idParam(userId))
        );
        jdbc.update(
            "UPDATE recurring_rules SET next_date = :next WHERE id = :rid AND user_id = :uid",
            new MapSqlParameterSource()
                .addValue("next", Date.valueOf(advanceDate(date, (String) row.get("frequency"))))
                .addValue("rid", dbValues.idParam(DbValues.toUuid(row.get("recurring_rule_id"))))
                .addValue("uid", dbValues.idParam(userId))
        );
        return tx;
    }

    @Transactional
    public void skipOccurrence(UUID userId, UUID occurrenceId) {
        jdbc.update(
            "UPDATE recurring_occurrences SET status = 'SKIPPED' WHERE id = :id AND user_id = :uid AND status = 'PENDING'",
            new MapSqlParameterSource().addValue("id", dbValues.idParam(occurrenceId)).addValue("uid", dbValues.idParam(userId))
        );
    }

    // ---- Savings Goals ----
    public List<SavingsGoalDto> listSavingsGoals(UUID userId) {
        return jdbc.query(
            "SELECT * FROM savings_goals WHERE user_id = :uid ORDER BY created_at DESC",
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> {
                Date d = rs.getDate("target_date");
                return new SavingsGoalDto(
                    DbValues.getUuid(rs, "id"),
                    rs.getString("name"),
                    rs.getLong("target_amount"),
                    rs.getLong("current_amount"),
                    d != null ? d.toLocalDate() : null,
                    DbValues.getBool(rs, "is_completed")
                );
            }
        );
    }

    @Transactional
    public SavingsGoalDto createSavingsGoal(UUID userId, SavingsGoalUpsertRequest req) {
        UUID id = UUID.randomUUID();
        boolean done = req.currentAmount() >= req.targetAmount();
        jdbc.update(
            """
            INSERT INTO savings_goals (id, user_id, name, target_amount, current_amount, target_date, is_completed)
            VALUES (:id, :uid, :name, :target, :current, :date, :done)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("name", req.name().trim())
                .addValue("target", req.targetAmount())
                .addValue("current", req.currentAmount())
                .addValue("date", req.targetDate() != null ? Date.valueOf(req.targetDate()) : null)
                .addValue("done", dbValues.boolParam(done))
        );
        return new SavingsGoalDto(id, req.name().trim(), req.targetAmount(), req.currentAmount(), req.targetDate(), done);
    }

    @Transactional
    public SavingsGoalDto updateSavingsGoal(UUID userId, UUID id, SavingsGoalUpsertRequest req) {
        boolean done = req.currentAmount() >= req.targetAmount();
        int updated = jdbc.update(
            """
            UPDATE savings_goals
            SET name = :name, target_amount = :target, current_amount = :current,
                target_date = :date, is_completed = :done, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid
            """,
            new MapSqlParameterSource()
                .addValue("name", req.name().trim())
                .addValue("target", req.targetAmount())
                .addValue("current", req.currentAmount())
                .addValue("date", req.targetDate() != null ? Date.valueOf(req.targetDate()) : null)
                .addValue("done", dbValues.boolParam(done))
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "SAVINGS_NOT_FOUND", "저축 목표를 찾을 수 없습니다.");
        return new SavingsGoalDto(id, req.name().trim(), req.targetAmount(), req.currentAmount(), req.targetDate(), done);
    }

    @Transactional
    public void deleteSavingsGoal(UUID userId, UUID id) {
        jdbc.update("DELETE FROM savings_goals WHERE id = :id AND user_id = :uid", Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId)));
    }

    // ---- Dashboard & Statistics ----
    public DashboardSummaryDto getDashboard(UUID userId, String yearMonth) {
        List<AccountDto> accounts = listAccounts(userId);
        long totalBal = accounts.stream().filter(AccountDto::isActive).mapToLong(AccountDto::balance).sum();
        Set<UUID> activeAccountIds = accounts.stream()
            .filter(AccountDto::isActive)
            .map(AccountDto::id)
            .collect(Collectors.toSet());
        Set<UUID> superseded = loadSupersededTxIds(userId);
        List<TransactionDto> monthTxs = listTransactions(userId, yearMonth, null, null, null, null, null, null);
        InternalTransferPairIds internalPairs = findInternalTransferPairIds(monthTxs, superseded, activeAccountIds);
        long income = monthTxs.stream()
            .filter(t -> isEffectiveTx(t, superseded)
                && "INCOME".equals(t.txType())
                && !internalPairs.incomeIds().contains(t.id()))
            .mapToLong(TransactionDto::amount)
            .sum();
        long expense = monthTxs.stream()
            .filter(t -> isEffectiveTx(t, superseded)
                && "EXPENSE".equals(t.txType())
                && !internalPairs.expenseIds().contains(t.id()))
            .mapToLong(TransactionDto::amount)
            .sum();
        List<SavingsGoalDto> goals = listSavingsGoals(userId);
        long savTarget = goals.stream().mapToLong(SavingsGoalDto::targetAmount).sum();
        // Auto-sync savings current amount with dashboard total net worth (sum of active accounts).
        // Stored savings_goals.current_amount remains preserved for manual reference.
        long savCur = totalBal;
        int savRate = computeCappedRate(savCur, savTarget);

        Integer connected = jdbc.queryForObject(
            "SELECT COUNT(*) FROM bank_connections WHERE user_id = :uid AND status = 'CONNECTED'",
            Map.of("uid", dbValues.idParam(userId)),
            Integer.class
        );
        Integer issues = jdbc.queryForObject(
            "SELECT COUNT(*) FROM bank_connections WHERE user_id = :uid AND status IN ('EXPIRED', 'ERROR')",
            Map.of("uid", dbValues.idParam(userId)),
            Integer.class
        );
        List<Instant> lastSyncs = jdbc.query(
            "SELECT MAX(last_synced_at) AS ts FROM bank_connections WHERE user_id = :uid",
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> DbValues.getInstant(rs, "ts")
        );
        Instant lastSync = lastSyncs.isEmpty() ? null : lastSyncs.get(0);

        return new DashboardSummaryDto(
            yearMonth, totalBal, totalBal, income, expense, income - expense,
            getMonthBudget(userId, yearMonth, superseded),
            savTarget, savCur, savRate,
            monthTxs.stream().limit(5).toList(),
            accounts,
            buildSeries(userId, yearMonth, 6, totalBal, superseded),
            buildBreakdown(userId, monthTxs, "EXPENSE", superseded).stream().limit(5).toList(),
            new BankSummaryDto(
                BankCatalog.ALL.size(),
                connected != null ? connected : 0,
                issues != null ? issues : 0,
                lastSync,
                properties.bank().mockEnabled()
            )
        );
    }

    public StatisticsSummaryDto getStatistics(UUID userId, String yearMonth) {
        YearMonth ym = YearMonth.parse(yearMonth);
        String year = yearMonth.substring(0, 4);
        String prevYm = ym.minusMonths(1).toString();
        Set<UUID> superseded = loadSupersededTxIds(userId);
        List<TransactionDto> monthTxs = listTransactions(userId, yearMonth, null, null, null, null, null, null);
        long income = monthTxs.stream().filter(t -> isEffectiveTx(t, superseded) && "INCOME".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
        long expense = monthTxs.stream().filter(t -> isEffectiveTx(t, superseded) && "EXPENSE".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
        List<TransactionDto> prevMonthTxs = listTransactions(userId, prevYm, null, null, null, null, null, null);
        long prevExp = prevMonthTxs.stream()
            .filter(t -> isEffectiveTx(t, superseded) && "EXPENSE".equals(t.txType()))
            .mapToLong(TransactionDto::amount).sum();
        List<TransactionDto> yearTxs = listTransactions(
            userId, null, LocalDate.of(Integer.parseInt(year), 1, 1), LocalDate.of(Integer.parseInt(year), 12, 31),
            null, null, null, null
        );
        long yearIncome = yearTxs.stream()
            .filter(t -> isEffectiveTx(t, superseded) && "INCOME".equals(t.txType()))
            .mapToLong(TransactionDto::amount).sum();
        long yearExpense = yearTxs.stream()
            .filter(t -> isEffectiveTx(t, superseded) && "EXPENSE".equals(t.txType()))
            .mapToLong(TransactionDto::amount).sum();
        long totalBal = listAccounts(userId).stream().filter(AccountDto::isActive).mapToLong(AccountDto::balance).sum();
        return new StatisticsSummaryDto(
            yearMonth, income, expense, income - expense,
            income > 0 ? (int) Math.round(((income - expense) * 100.0) / income) : 0,
            expense - prevExp,
            yearIncome,
            yearExpense,
            buildBreakdown(userId, monthTxs, "EXPENSE", superseded),
            buildBreakdown(userId, monthTxs, "INCOME", superseded),
            buildSeries(userId, yearMonth, 6, totalBal, superseded),
            buildSeries(userId, yearMonth, 12, totalBal, superseded)
        );
    }

    private List<CategoryBreakdownDto> buildBreakdown(UUID userId, List<TransactionDto> txs, String type, Set<UUID> superseded) {
        List<TransactionDto> filtered = txs.stream().filter(t -> isEffectiveTx(t, superseded) && type.equals(t.txType())).toList();
        long total = filtered.stream().mapToLong(TransactionDto::amount).sum();
        if (total <= 0) return List.of();
        Map<UUID, CategoryDto> catMap = listCategories(userId).stream().collect(Collectors.toMap(CategoryDto::id, c -> c));
        Map<UUID, Long> sums = new HashMap<>();
        long uncategorized = 0;
        for (TransactionDto t : filtered) {
            if (t.categoryId() == null) uncategorized += t.amount();
            else sums.merge(t.categoryId(), t.amount(), Long::sum);
        }
        List<CategoryBreakdownDto> out = new ArrayList<>();
        sums.forEach((cid, amt) -> {
            CategoryDto c = catMap.get(cid);
            out.add(new CategoryBreakdownDto(
                cid, c != null ? c.name() : "미분류", c != null ? c.color() : "#6F7C75",
                amt, (int) Math.round((amt * 100.0) / total)
            ));
        });
        if (uncategorized > 0) {
            out.add(new CategoryBreakdownDto(null, "미분류", "#6F7C75", uncategorized, (int) Math.round((uncategorized * 100.0) / total)));
        }
        out.sort(Comparator.comparingLong(CategoryBreakdownDto::amount).reversed());
        return out;
    }

    private List<MonthlyPointDto> buildSeries(UUID userId, String endYearMonth, int count, long currentTotalAssets, Set<UUID> superseded) {
        YearMonth end = YearMonth.parse(endYearMonth);
        List<MonthlyPointDto> raw = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            YearMonth ym = end.minusMonths(i);
            String ymStr = ym.toString();
            List<TransactionDto> txs = listTransactions(userId, ymStr, null, null, null, null, null, null);
            long inc = txs.stream().filter(t -> isEffectiveTx(t, superseded) && "INCOME".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
            long exp = txs.stream().filter(t -> isEffectiveTx(t, superseded) && "EXPENSE".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
            raw.add(new MonthlyPointDto(ymStr, ym.getMonthValue() + "월", inc, exp, inc - exp, 0));
        }
        long running = currentTotalAssets;
        List<MonthlyPointDto> result = new ArrayList<>(Collections.nCopies(raw.size(), null));
        for (int i = raw.size() - 1; i >= 0; i--) {
            MonthlyPointDto p = raw.get(i);
            result.set(i, new MonthlyPointDto(p.yearMonth(), p.label(), p.income(), p.expense(), p.net(), Math.max(0, running)));
            running -= p.net();
        }
        return result;
    }

    private void validateOwnershipAndTransfer(UUID userId, String txType, UUID accId, UUID fromId, UUID toId, UUID catId) {
        if ("TRANSFER".equals(txType)) {
            if (fromId == null || toId == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TRANSFER", "출금 계좌와 입금 계좌를 모두 선택해 주세요.");
            }
            if (fromId.equals(toId)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "SAME_ACCOUNT_TRANSFER", "출금 계좌와 입금 계좌가 같을 수 없습니다.");
            }
            ensureAccountOwned(userId, fromId);
            ensureAccountOwned(userId, toId);
        } else {
            if (accId != null) ensureAccountOwned(userId, accId);
            if (catId != null) ensureCategoryOwned(userId, catId);
        }
    }

    private void ensureAccountOwned(UUID userId, UUID accountId) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM accounts WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(accountId), "uid", dbValues.idParam(userId)),
            Integer.class
        );
        if (count == null || count == 0) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_ACCESS_DENIED", "접근할 수 없는 계좌입니다.");
        }
    }

    private void ensureCategoryOwned(UUID userId, UUID categoryId) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM categories WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(categoryId), "uid", dbValues.idParam(userId)),
            Integer.class
        );
        if (count == null || count == 0) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CATEGORY_ACCESS_DENIED", "접근할 수 없는 카테고리입니다.");
        }
    }

    private LocalDate advanceDate(LocalDate d, String freq) {
        return switch (freq) {
            case "DAILY" -> d.plusDays(1);
            case "WEEKLY" -> d.plusWeeks(1);
            case "MONTHLY" -> d.plusMonths(1);
            case "YEARLY" -> d.plusYears(1);
            default -> d.plusMonths(1);
        };
    }

    private boolean isEligibleOriginalTypeAndAmount(
        String targetStatus,
        String targetType,
        long targetAmount,
        String originalType,
        long originalAmount
    ) {
        if (targetType != null && targetType.equals(originalType)) {
            return true;
        }
        // Cross-type link is allowed only for full CANCELED/refund transactions with exact matching amount
        return "CANCELED".equals(targetStatus) && targetAmount == originalAmount;
    }

    private Set<UUID> loadSupersededTxIds(UUID userId) {
        List<UUID> ids = jdbc.query(
            """
            SELECT DISTINCT original_tx_id
            FROM transactions
            WHERE user_id = :uid
              AND deleted_at IS NULL
              AND original_tx_id IS NOT NULL
            """,
            Map.of("uid", dbValues.idParam(userId)),
            (rs, i) -> DbValues.getUuid(rs, "original_tx_id")
        );
        Set<UUID> out = new HashSet<>();
        for (UUID id : ids) {
            if (id != null) out.add(id);
        }
        return out;
    }

    private Set<UUID> supersededTxIds(List<TransactionDto> txs) {
        return txs.stream()
            .map(TransactionDto::originalTxId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }

    private boolean isEffectiveTx(TransactionDto tx, Set<UUID> supersededIds) {
        return !"CANCELED".equals(tx.txStatus()) && !supersededIds.contains(tx.id());
    }

    private String csvCell(Object v) {
        String s = v == null ? "" : String.valueOf(v);
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private TransactionDto mapTx(ResultSet rs, int rowNum) throws SQLException {
        return new TransactionDto(
            DbValues.getUuid(rs, "id"),
            rs.getString("tx_type"),
            rs.getLong("amount"),
            rs.getDate("tx_date").toLocalDate(),
            DbValues.getUuid(rs, "category_id"),
            DbValues.getUuid(rs, "account_id"),
            DbValues.getUuid(rs, "from_account_id"),
            DbValues.getUuid(rs, "to_account_id"),
            DbValues.getUuid(rs, "recurring_rule_id"),
            DbValues.nonNullStr(rs.getString("title")),
            DbValues.nonNullStr(rs.getString("memo")),
            rs.getString("source_type"),
            rs.getString("external_tx_id"),
            rs.getString("import_hash"),
            DbValues.nonNullStr(rs.getString("tx_status")).isEmpty() ? "NORMAL" : rs.getString("tx_status"),
            DbValues.getUuid(rs, "original_tx_id"),
            DbValues.nonNullStr(rs.getString("category_source")).isEmpty() ? "USER" : rs.getString("category_source"),
            rs.getInt("category_confidence"),
            DbValues.nonNullStr(rs.getString("payment_method")).isEmpty() ? "CASH" : rs.getString("payment_method"),
            resolvePaymentMethodSnapshot(rs.getString("payment_method"), rs.getString("payment_method_name")),
            DbValues.getInstant(rs, "deleted_at"),
            DbValues.getInstant(rs, "created_at"),
            DbValues.getInstant(rs, "updated_at")
        );
    }

    private String resolvePaymentMethodSnapshot(String code, String snapshotName) {
        if (snapshotName != null && !snapshotName.isBlank()) {
            return snapshotName;
        }
        String normalized = code == null ? "CASH" : code.trim().toUpperCase();
        return switch (normalized) {
            case "CASH" -> "현금";
            case "TRANSFER" -> "계좌이체";
            case "DEBIT_CARD" -> "체크카드";
            case "CREDIT_CARD" -> "신용카드";
            case "OTHER" -> "기타";
            default -> "현금";
        };
    }
}

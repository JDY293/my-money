package com.mymoney.ledger;

import com.mymoney.bank.BankCatalog;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {
    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties properties;
    private final DbValues dbValues;

    public LedgerService(NamedParameterJdbcTemplate jdbc, AppProperties properties, DbValues dbValues) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.dbValues = dbValues;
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

    @Transactional
    public AccountDto createAccount(UUID userId, AccountUpsertRequest req) {
        UUID id = UUID.randomUUID();
        jdbc.update(
            """
            INSERT INTO accounts (id, user_id, name, account_type, initial_balance, is_active)
            VALUES (:id, :uid, :name, :type, :init, :isActive)
            """,
            new MapSqlParameterSource()
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("name", req.name().trim())
                .addValue("type", req.accountType().trim())
                .addValue("init", req.initialBalance())
                .addValue("isActive", dbValues.boolParam(true))
        );
        return getAccount(userId, id);
    }

    @Transactional
    public AccountDto updateAccount(UUID userId, UUID id, AccountUpsertRequest req) {
        int updated = jdbc.update(
            """
            UPDATE accounts
            SET name = :name, account_type = :type, initial_balance = :init, updated_at = CURRENT_TIMESTAMP
            WHERE id = :id AND user_id = :uid
            """,
            new MapSqlParameterSource()
                .addValue("name", req.name().trim())
                .addValue("type", req.accountType().trim())
                .addValue("init", req.initialBalance())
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
            SELECT c.*, (SELECT COUNT(*) FROM transactions t WHERE t.user_id = :uid AND t.category_id = c.id) AS tx_count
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
        StringBuilder sql = new StringBuilder("SELECT * FROM transactions WHERE user_id = :uid");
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
            "SELECT * FROM transactions WHERE id = :id AND user_id = :uid",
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
                .addValue("title", req.title() != null ? req.title().trim() : existing.title())
                .addValue("memo", req.memo() != null ? req.memo().trim() : existing.memo())
                .addValue("catSource", nextCatSource)
                .addValue("catConf", nextCatConfidence)
                .addValue("id", dbValues.idParam(id))
                .addValue("uid", dbValues.idParam(userId))
        );
        return getTransaction(userId, id);
    }

    @Transactional
    public void deleteTransaction(UUID userId, UUID id) {
        int deleted = jdbc.update(
            "DELETE FROM transactions WHERE id = :id AND user_id = :uid",
            Map.of("id", dbValues.idParam(id), "uid", dbValues.idParam(userId))
        );
        if (deleted == 0) throw new ApiException(HttpStatus.NOT_FOUND, "TX_NOT_FOUND", "거래를 찾을 수 없습니다.");
    }

    public List<ImportCandidateDto> previewImport(UUID userId, List<ImportCandidateDto> rows) {
        Set<String> existing = new HashSet<>(jdbc.queryForList(
            "SELECT import_hash FROM transactions WHERE user_id = :uid AND import_hash IS NOT NULL",
            Map.of("uid", dbValues.idParam(userId)),
            String.class
        ));
        return rows.stream()
            .map(r -> {
                boolean dup = r.importHash() != null && existing.contains(r.importHash());
                return new ImportCandidateDto(
                    r.tempId(), !dup, dup, r.importHash(), "EXCEL_IMPORT",
                    r.dateTime(), r.txDate(), r.txType(), r.amount(), r.title(),
                    r.memo(), r.txKind(), r.accountId(), r.categoryId()
                );
            })
            .toList();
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
                null, null, r.title(), r.memo(), "EXCEL_IMPORT", null, r.importHash()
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
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, amount FROM budgets WHERE user_id = :uid AND year_month = :ym AND category_id IS NULL",
            new MapSqlParameterSource().addValue("uid", dbValues.idParam(userId)).addValue("ym", yearMonth)
        );
        if (rows.isEmpty()) return null;
        long amount = ((Number) rows.get(0).get("amount")).longValue();
        List<TransactionDto> expTxs = listTransactions(userId, yearMonth, null, null, "EXPENSE", null, null, null);
        Set<UUID> superseded = supersededTxIds(listTransactions(userId, yearMonth, null, null, null, null, null, null));
        long spent = expTxs.stream().filter(t -> isEffectiveTx(t, superseded)).mapToLong(TransactionDto::amount).sum();
        int rate = amount > 0 ? (int) Math.round((spent * 100.0) / amount) : 0;
        return new BudgetDto(DbValues.toUuid(rows.get(0).get("id")), yearMonth, null, amount, spent, amount - spent, rate);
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
        List<TransactionDto> monthTxs = listTransactions(userId, yearMonth, null, null, null, null, null, null);
        Set<UUID> superseded = supersededTxIds(monthTxs);
        long income = monthTxs.stream().filter(t -> isEffectiveTx(t, superseded) && "INCOME".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
        long expense = monthTxs.stream().filter(t -> isEffectiveTx(t, superseded) && "EXPENSE".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
        List<SavingsGoalDto> goals = listSavingsGoals(userId);
        long savTarget = goals.stream().mapToLong(SavingsGoalDto::targetAmount).sum();
        long savCur = goals.stream().mapToLong(SavingsGoalDto::currentAmount).sum();
        int savRate = savTarget > 0 ? (int) Math.round((savCur * 100.0) / savTarget) : 0;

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
            getMonthBudget(userId, yearMonth),
            savTarget, savCur, savRate,
            monthTxs.stream().limit(5).toList(),
            accounts,
            buildSeries(userId, yearMonth, 6, totalBal),
            buildBreakdown(userId, monthTxs, "EXPENSE").stream().limit(5).toList(),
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
        List<TransactionDto> monthTxs = listTransactions(userId, yearMonth, null, null, null, null, null, null);
        Set<UUID> superseded = supersededTxIds(monthTxs);
        long income = monthTxs.stream().filter(t -> isEffectiveTx(t, superseded) && "INCOME".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
        long expense = monthTxs.stream().filter(t -> isEffectiveTx(t, superseded) && "EXPENSE".equals(t.txType())).mapToLong(TransactionDto::amount).sum();
        long prevExp = listTransactions(userId, prevYm, null, null, "EXPENSE", null, null, null)
            .stream().mapToLong(TransactionDto::amount).sum();
        List<TransactionDto> yearTxs = listTransactions(
            userId, null, LocalDate.of(Integer.parseInt(year), 1, 1), LocalDate.of(Integer.parseInt(year), 12, 31),
            null, null, null, null
        );
        long totalBal = listAccounts(userId).stream().filter(AccountDto::isActive).mapToLong(AccountDto::balance).sum();
        return new StatisticsSummaryDto(
            yearMonth, income, expense, income - expense,
            income > 0 ? (int) Math.round(((income - expense) * 100.0) / income) : 0,
            expense - prevExp,
            yearTxs.stream().filter(t -> "INCOME".equals(t.txType())).mapToLong(TransactionDto::amount).sum(),
            yearTxs.stream().filter(t -> "EXPENSE".equals(t.txType())).mapToLong(TransactionDto::amount).sum(),
            buildBreakdown(userId, monthTxs, "EXPENSE"),
            buildBreakdown(userId, monthTxs, "INCOME"),
            buildSeries(userId, yearMonth, 6, totalBal),
            buildSeries(userId, yearMonth, 12, totalBal)
        );
    }

    private List<CategoryBreakdownDto> buildBreakdown(UUID userId, List<TransactionDto> txs, String type) {
        Set<UUID> superseded = supersededTxIds(txs);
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

    private List<MonthlyPointDto> buildSeries(UUID userId, String endYearMonth, int count, long currentTotalAssets) {
        YearMonth end = YearMonth.parse(endYearMonth);
        List<MonthlyPointDto> raw = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            YearMonth ym = end.minusMonths(i);
            String ymStr = ym.toString();
            List<TransactionDto> txs = listTransactions(userId, ymStr, null, null, null, null, null, null);
            Set<UUID> superseded = supersededTxIds(txs);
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
            DbValues.getInstant(rs, "created_at"),
            DbValues.getInstant(rs, "updated_at")
        );
    }
}

package com.mymoney.classification;

import com.mymoney.bank.TransactionCategorizer;
import com.mymoney.common.DbValues;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 거래처 기반 거래내용·카테고리 자동 분류 오케스트레이터.
 *
 * 처리 순서:
 * 1. 거래처명 정규화
 * 2. 동일 사용자/유형/거래처의 기존 분류 이력 조회 (USER 우선) -> 있으면 AI 미호출 재사용
 * 3. 이력이 없으면 현재 사용자의 등록 카테고리명 목록만 담아 AI 분석 시도 (timeout 제한)
 * 4. AI 응답을 DB의 실제 등록 카테고리 ID로 엄격 재검증 (신규 카테고리 생성 금지)
 * 5. AI 미연결/실패/타임아웃/미등록 카테고리 반환 시 기존 규칙 분류기(TransactionCategorizer) fallback
 * 6. 그래도 매칭 실패 시 기존 '기타' 카테고리(또는 null)로 안전하게 저장
 */
@Service
public class MerchantClassificationService {
    private static final Logger log = LoggerFactory.getLogger(MerchantClassificationService.class);
    private static final int MIN_CONFIDENCE_TO_ACCEPT_AI = 60;
    // Verified explicit merchant -> representative existing category mappings (NO new categories created).
    private static final Map<String, String> VERIFIED_MERCHANT_CATEGORIES = Map.of(
        "ikea", "쇼핑",
        "이케아", "쇼핑"
    );

    private final NamedParameterJdbcTemplate jdbc;
    private final DbValues dbValues;
    private final TransactionCategorizer ruleCategorizer;
    private final AiMerchantClassifier aiClassifier;
    private final TransactionTemplate txTemplate;
    private final long aiTimeoutMs;

    public MerchantClassificationService(
        NamedParameterJdbcTemplate jdbc,
        DbValues dbValues,
        TransactionCategorizer ruleCategorizer,
        AiMerchantClassifier aiClassifier,
        PlatformTransactionManager txManager,
        @Value("${app.classification.ai-timeout-ms:7000}") long aiTimeoutMs
    ) {
        this.jdbc = jdbc;
        this.dbValues = dbValues;
        this.ruleCategorizer = ruleCategorizer;
        this.aiClassifier = aiClassifier;
        this.txTemplate = new TransactionTemplate(txManager);
        this.aiTimeoutMs = Math.max(100L, aiTimeoutMs);
    }

    public record ClassificationDecision(
        UUID categoryId,
        String title,
        String categorySource,
        int confidence,
        boolean needsReview,
        String method
    ) {}

    public ClassificationDecision classifyAndResolve(
        UUID userId,
        String txType,
        String rawCounterparty,
        String memo,
        String bankCode
    ) {
        return classifyAndResolve(userId, txType, rawCounterparty, memo, bankCode, Boolean.FALSE);
    }

    public ClassificationDecision classifyAndResolve(
        UUID userId,
        String txType,
        String rawCounterparty,
        String memo,
        String bankCode,
        Boolean transferDetected
    ) {
        MerchantNameNormalizer.NormalizedMerchant norm = MerchantNameNormalizer.normalize(rawCounterparty);
        String conciseTitle = MerchantNameNormalizer.buildConciseTitle(txType, norm.displayName(), bankCode);
        Map<String, UUID> userCategories = loadUserCategoriesByName(userId, txType);
        UUID fallbackOtherId = userCategories.get("기타");

        // 0. Explicit bank transfer transactions (TRUE) are NEVER classified as merchants,
        //    NEVER sent to AI, and NEVER stored in merchant_classification_rules.
        if (Boolean.TRUE.equals(transferDetected) || "TRANSFER".equals(txType)) {
            return new ClassificationDecision(fallbackOtherId, conciseTitle, "AUTO", 30, true, "TRANSFER_SKIP");
        }

        // 0b. Unknown transfer status (NULL) MUST NOT be treated as a general merchant:
        //     skip history, deterministic rules, verified mappings, and AI completely.
        if (transferDetected == null) {
            return new ClassificationDecision(fallbackOtherId, conciseTitle, "AUTO", 30, true, "TRANSFER_UNKNOWN_SKIP_AI");
        }

        if (norm.key().isEmpty()) {
            return new ClassificationDecision(fallbackOtherId, conciseTitle, "AUTO", 20, true, "EMPTY_MERCHANT");
        }

        // 1. Reuse existing per-user merchant history (USER priority, NO AI call!)
        ClassificationDecision fromHistory = findHistoryDecision(userId, txType, norm.key(), userCategories, conciseTitle);
        if (fromHistory != null) {
            return fromHistory;
        }

        // 2. Deterministic rule-based classification BEFORE AI (0ms, no CPU/model call for known merchants)
        TransactionCategorizer.Classification rule = ruleCategorizer.classify(txType, norm.displayName(), memo);
        UUID ruleCatId = userCategories.get(rule.categoryName());
        if (ruleCatId != null && !rule.needsReview()) {
            saveLearnedRuleIfAbsent(userId, txType, norm.key(), norm.displayName(), conciseTitle, ruleCatId, "RULE", rule.confidence());
            return new ClassificationDecision(ruleCatId, conciseTitle, "AUTO", rule.confidence(), false, "RULE");
        }

        // 3. Verified explicit merchant mapping (only when user has that exact registered category)
        String verifiedCatName = "EXPENSE".equals(txType) ? VERIFIED_MERCHANT_CATEGORIES.get(norm.key()) : null;
        if (verifiedCatName != null) {
            UUID verifiedCatId = userCategories.get(verifiedCatName);
            if (verifiedCatId != null) {
                saveLearnedRuleIfAbsent(userId, txType, norm.key(), norm.displayName(), conciseTitle, verifiedCatId, "RULE", 90);
                return new ClassificationDecision(verifiedCatId, conciseTitle, "AUTO", 90, false, "VERIFIED_MAP");
            }
        }

        // 4. Only confirmed non-transfer transactions (transferDetected == FALSE) reach AI.

        // 4. Try pluggable AI classifier ONLY for novel/ambiguous merchants.
        //    AI results are ALWAYS recommendation-only (needsReview=true), never auto-finalized even at confidence=100.
        if (!userCategories.isEmpty()) {
            List<String> availableNames = List.copyOf(userCategories.keySet());
            AiMerchantClassifier.AiClassificationRequest req =
                new AiMerchantClassifier.AiClassificationRequest(txType, norm.key(), availableNames);
            AiMerchantClassifier.AiClassificationResult aiResult = invokeAiSafely(req);
            if (aiResult != null && aiResult.analyzed()) {
                String suggestedName = aiResult.suggestedCategoryName() == null ? "" : aiResult.suggestedCategoryName().trim();
                UUID matchedId = userCategories.get(suggestedName);
                if (matchedId != null && aiResult.confidence() >= MIN_CONFIDENCE_TO_ACCEPT_AI) {
                    String title = (aiResult.suggestedTitle() != null && !aiResult.suggestedTitle().isBlank())
                        ? aiResult.suggestedTitle().trim()
                        : conciseTitle;
                    saveLearnedRuleIfAbsent(userId, txType, norm.key(), norm.displayName(), title, matchedId, "AI", aiResult.confidence());
                    return new ClassificationDecision(
                        matchedId,
                        title,
                        "AI",
                        Math.min(100, Math.max(0, aiResult.confidence())),
                        true,
                        "AI:" + aiResult.provider()
                    );
                }
                log.info("AI suggestion rejected (unregistered category or low confidence) provider={}", aiResult.provider());
            }
        }

        // 5. Fallback to '기타' (needsReview = true) when neither history, deterministic rule, verified map, nor AI resolved it
        return new ClassificationDecision(
            ruleCatId != null ? ruleCatId : fallbackOtherId,
            conciseTitle,
            "AUTO",
            rule.confidence(),
            true,
            "FALLBACK"
        );
    }

    /**
     * 사용자가 거래내역 화면에서 카테고리를 직접 수정하면 해당 거래처의 최우선(USER) 분류 이력으로 저장한다.
     * 기존 AI/RULE 이력보다 항상 우선 적용된다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void learnFromUserUpdate(UUID userId, String txType, String rawCounterparty, String title, UUID categoryId) {
        if (!"INCOME".equals(txType) && !"EXPENSE".equals(txType)) {
            return;
        }
        if (categoryId == null) {
            return;
        }
        MerchantNameNormalizer.NormalizedMerchant norm = MerchantNameNormalizer.normalize(rawCounterparty);
        if (norm.key().isEmpty()) {
            return;
        }
        // Verify category strictly belongs to this user and matches tx_type
        Integer validCat = jdbc.queryForObject(
            "SELECT COUNT(*) FROM categories WHERE id = :catId AND user_id = :uid AND tx_type = :type",
            new MapSqlParameterSource()
                .addValue("catId", dbValues.idParam(categoryId))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("type", txType),
            Integer.class
        );
        if (validCat == null || validCat == 0) {
            return;
        }
        String defaultTitle = (title != null && !title.isBlank())
            ? title.trim()
            : MerchantNameNormalizer.buildConciseTitle(txType, norm.displayName(), null);
        if (defaultTitle.length() > 200) {
            defaultTitle = defaultTitle.substring(0, 200);
        }

        // Serialize concurrent USER rule upsert per user
        jdbc.queryForList(
            "SELECT id FROM users WHERE id = :uid FOR UPDATE",
            Map.of("uid", dbValues.idParam(userId)),
            Object.class
        );
        Instant now = Instant.now();
        int updated = jdbc.update(
            """
            UPDATE merchant_classification_rules
            SET display_merchant = :display,
                default_title = :title,
                category_id = :catId,
                source = 'USER',
                confidence = 100,
                updated_at = :now
            WHERE user_id = :uid AND tx_type = :type AND normalized_merchant = :key
            """,
            new MapSqlParameterSource()
                .addValue("display", norm.displayName())
                .addValue("title", defaultTitle)
                .addValue("catId", dbValues.idParam(categoryId))
                .addValue("now", Timestamp.from(now))
                .addValue("uid", dbValues.idParam(userId))
                .addValue("type", txType)
                .addValue("key", norm.key())
        );
        if (updated == 0) {
            jdbc.update(
                """
                INSERT INTO merchant_classification_rules (
                    id, user_id, tx_type, normalized_merchant, display_merchant,
                    default_title, category_id, source, confidence, created_at, updated_at
                ) VALUES (
                    :id, :uid, :type, :key, :display,
                    :title, :catId, 'USER', 100, :now, :now
                )
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(UUID.randomUUID()))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("type", txType)
                    .addValue("key", norm.key())
                    .addValue("display", norm.displayName())
                    .addValue("title", defaultTitle)
                    .addValue("catId", dbValues.idParam(categoryId))
                    .addValue("now", Timestamp.from(now))
            );
        }
    }

    private ClassificationDecision findHistoryDecision(
        UUID userId,
        String txType,
        String normalizedKey,
        Map<String, UUID> userCategories,
        String fallbackTitle
    ) {
        List<Map<String, Object>> rows = jdbc.queryForList(
            """
            SELECT category_id, default_title, source, confidence
            FROM merchant_classification_rules
            WHERE user_id = :uid AND tx_type = :type AND normalized_merchant = :key
            """,
            new MapSqlParameterSource()
                .addValue("uid", dbValues.idParam(userId))
                .addValue("type", txType)
                .addValue("key", normalizedKey)
        );
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> r = rows.get(0);
        UUID catId = DbValues.toUuid(r.get("category_id"));
        if (catId == null || !userCategories.containsValue(catId)) {
            return null;
        }
        String src = String.valueOf(r.get("source"));
        String title = r.get("default_title") != null ? String.valueOf(r.get("default_title")) : fallbackTitle;
        int conf = r.get("confidence") instanceof Number n ? n.intValue() : 100;
        String txCatSource = "USER".equals(src) ? "USER" : ("AI".equals(src) ? "AI" : "AUTO");
        // AI rules ALWAYS remain needsReview=true (recommendation-only) when reused; USER rules auto-apply.
        boolean needsReview = !"USER".equals(src) && ("AI".equals(src) || conf < 75);
        return new ClassificationDecision(catId, title, txCatSource, conf, needsReview, "HISTORY:" + src);
    }

    private void saveLearnedRuleIfAbsent(
        UUID userId,
        String txType,
        String key,
        String display,
        String title,
        UUID categoryId,
        String source,
        int confidence
    ) {
        txTemplate.executeWithoutResult(status -> {
            // 1. Acquire per-user row lock FIRST (never held during AI call!)
            jdbc.queryForList(
                "SELECT id FROM users WHERE id = :uid FOR UPDATE",
                Map.of("uid", dbValues.idParam(userId)),
                Object.class
            );
            // 2. Re-check existing rule AFTER acquiring lock
            Long exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = :uid AND tx_type = :type AND normalized_merchant = :key",
                new MapSqlParameterSource()
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("type", txType)
                    .addValue("key", key),
                Long.class
            );
            if (exists != null && exists > 0) {
                return;
            }
            // 3. Insert only when absent (never overwrites existing USER/AI/RULE)
            Instant now = Instant.now();
            jdbc.update(
                """
                INSERT INTO merchant_classification_rules (
                    id, user_id, tx_type, normalized_merchant, display_merchant,
                    default_title, category_id, source, confidence, created_at, updated_at
                ) VALUES (
                    :id, :uid, :type, :key, :display,
                    :title, :catId, :source, :conf, :now, :now
                )
                """,
                new MapSqlParameterSource()
                    .addValue("id", dbValues.idParam(UUID.randomUUID()))
                    .addValue("uid", dbValues.idParam(userId))
                    .addValue("type", txType)
                    .addValue("key", key)
                    .addValue("display", display)
                    .addValue("title", title.length() > 200 ? title.substring(0, 200) : title)
                    .addValue("catId", dbValues.idParam(categoryId))
                    .addValue("source", source)
                    .addValue("conf", Math.min(100, Math.max(0, confidence)))
                    .addValue("now", Timestamp.from(now))
            );
        });
    }

    private AiMerchantClassifier.AiClassificationResult invokeAiSafely(AiMerchantClassifier.AiClassificationRequest req) {
        CompletableFuture<AiMerchantClassifier.AiClassificationResult> future =
            CompletableFuture.supplyAsync(() -> aiClassifier.classify(req));
        try {
            return future.get(aiTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            log.warn("AI classification timed out after {}ms; falling back safely", aiTimeoutMs);
            return AiMerchantClassifier.AiClassificationResult.notAnalyzed("TIMEOUT");
        } catch (Exception ex) {
            log.warn("AI classification failed error={}; falling back safely", ex.getClass().getSimpleName());
            return AiMerchantClassifier.AiClassificationResult.notAnalyzed("ERROR");
        }
    }

    private Map<String, UUID> loadUserCategoriesByName(UUID userId, String txType) {
        Map<String, UUID> map = new LinkedHashMap<>();
        jdbc.query(
            "SELECT id, name FROM categories WHERE user_id = :uid AND tx_type = :type ORDER BY name ASC",
            Map.of("uid", dbValues.idParam(userId), "type", txType),
            rs -> {
                map.put(rs.getString("name"), DbValues.getUuid(rs, "id"));
            }
        );
        return map;
    }
}

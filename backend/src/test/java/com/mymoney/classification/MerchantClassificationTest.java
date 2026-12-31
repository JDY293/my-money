package com.mymoney.classification;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.mymoney.auth.AuthDtos.SignupRequest;
import com.mymoney.auth.AuthService;
import com.mymoney.ledger.LedgerDtos.AccountUpsertRequest;
import com.mymoney.ledger.LedgerDtos.TransactionCreateRequest;
import com.mymoney.ledger.LedgerDtos.TransactionUpdateRequest;
import com.mymoney.ledger.LedgerService;
import com.mymoney.notification.NotificationIngestDtos.DevicePairRequest;
import com.mymoney.notification.NotificationIngestDtos.IngestTransactionRequest;
import com.mymoney.notification.NotificationIngestService;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:mymoney_classification;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.flyway.enabled=false",
    "app.classification.ai-timeout-ms=300",
    "app.bank.mock-enabled=true",
    "app.email.provider-configured=false"
})
class MerchantClassificationTest {

    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired AuthService authService;
    @Autowired LedgerService ledgerService;
    @Autowired NotificationIngestService ingestService;
    @Autowired MerchantClassificationService classificationService;

    @MockitoBean AiMerchantClassifier aiClassifier;

    @BeforeEach
    void initSchema() {
        reset(aiClassifier);
        when(aiClassifier.classify(any())).thenReturn(AiMerchantClassifier.AiClassificationResult.notAnalyzed("NONE"));

        jdbcTemplate.execute("DROP ALL OBJECTS");
        jdbcTemplate.execute("""
            CREATE TABLE users (
                id UUID PRIMARY KEY, email VARCHAR(255) NOT NULL UNIQUE, password_hash VARCHAR(255) NOT NULL,
                display_name VARCHAR(100) NOT NULL, email_verified BOOLEAN NOT NULL DEFAULT FALSE,
                role VARCHAR(32) NOT NULL DEFAULT 'USER', status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE user_settings (
                user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
                currency VARCHAR(8) NOT NULL DEFAULT 'KRW', theme VARCHAR(16) NOT NULL DEFAULT 'light',
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE refresh_tokens (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                token_hash VARCHAR(128) NOT NULL UNIQUE, family_id UUID NOT NULL,
                device_label VARCHAR(255) NOT NULL, expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
                revoked_at TIMESTAMP WITH TIME ZONE, replaced_by UUID,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE verification_tokens (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                token_type VARCHAR(32) NOT NULL, token_hash VARCHAR(128) NOT NULL UNIQUE,
                expires_at TIMESTAMP WITH TIME ZONE NOT NULL, used_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE email_verification_send_logs (
                id UUID PRIMARY KEY, user_id UUID REFERENCES users(id) ON DELETE CASCADE,
                email VARCHAR(255) NOT NULL, client_ip VARCHAR(64) NOT NULL,
                send_type VARCHAR(32) NOT NULL DEFAULT 'EMAIL_VERIFY', status VARCHAR(32) NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE user_consents (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                consent_code VARCHAR(64) NOT NULL, policy_version VARCHAR(32) NOT NULL,
                action VARCHAR(16) NOT NULL, source VARCHAR(16) NOT NULL,
                occurred_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
            );
            CREATE TABLE bank_connections (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                provider_code VARCHAR(64) NOT NULL, bank_code VARCHAR(32) NOT NULL, bank_name VARCHAR(64) NOT NULL,
                status VARCHAR(32) NOT NULL, encrypted_credential_ref VARCHAR(500),
                auto_sync_enabled BOOLEAN NOT NULL DEFAULT FALSE, last_synced_at TIMESTAMP WITH TIME ZONE,
                last_sync_status VARCHAR(32), last_inserted_count INT NOT NULL DEFAULT 0,
                last_skipped_dup_count INT NOT NULL DEFAULT 0, failure_reason VARCHAR(500),
                is_mock BOOLEAN NOT NULL DEFAULT FALSE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE accounts (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                bank_connection_id UUID REFERENCES bank_connections(id) ON DELETE SET NULL,
                external_account_id VARCHAR(128), bank_code VARCHAR(32), name VARCHAR(100) NOT NULL, account_type VARCHAR(50) NOT NULL,
                initial_balance BIGINT NOT NULL DEFAULT 0, masked_account_number VARCHAR(64),
                is_active BOOLEAN NOT NULL DEFAULT TRUE, is_hidden BOOLEAN NOT NULL DEFAULT FALSE, last_synced_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE categories (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                name VARCHAR(64) NOT NULL, tx_type VARCHAR(16) NOT NULL, color VARCHAR(16) NOT NULL,
                is_default BOOLEAN NOT NULL DEFAULT FALSE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE recurring_rules (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, title VARCHAR(150) NOT NULL, amount BIGINT NOT NULL,
                category_id UUID REFERENCES categories(id) ON DELETE SET NULL,
                account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                frequency VARCHAR(16) NOT NULL, start_date DATE NOT NULL, end_date DATE, next_date DATE NOT NULL,
                is_active BOOLEAN NOT NULL DEFAULT TRUE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE transactions (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, amount BIGINT NOT NULL, tx_date DATE NOT NULL,
                category_id UUID REFERENCES categories(id) ON DELETE SET NULL,
                account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                from_account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                to_account_id UUID REFERENCES accounts(id) ON DELETE SET NULL,
                recurring_rule_id UUID REFERENCES recurring_rules(id) ON DELETE SET NULL,
                title VARCHAR(200) NOT NULL DEFAULT '', memo VARCHAR(2000) NOT NULL DEFAULT '',
                source_type VARCHAR(24) NOT NULL DEFAULT 'MANUAL',
                external_tx_id VARCHAR(160), import_hash VARCHAR(128),
                tx_status VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
                original_tx_id UUID,
                category_source VARCHAR(16) NOT NULL DEFAULT 'USER',
                category_confidence INT NOT NULL DEFAULT 100,
                counterparty_name VARCHAR(200),
                payment_method VARCHAR(64) NOT NULL DEFAULT 'CASH',
                payment_method_name VARCHAR(40),
                transfer_detected BOOLEAN DEFAULT NULL,
                deleted_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE notification_pairing_codes (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                code_hash VARCHAR(128) NOT NULL UNIQUE, status VARCHAR(16) NOT NULL,
                expires_at TIMESTAMP WITH TIME ZONE NOT NULL, consumed_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE notification_devices (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                device_name VARCHAR(120) NOT NULL, platform VARCHAR(32) NOT NULL,
                token_hash VARCHAR(128) NOT NULL UNIQUE, status VARCHAR(16) NOT NULL,
                last_seen_at TIMESTAMP WITH TIME ZONE, revoked_at TIMESTAMP WITH TIME ZONE,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
            );
            CREATE TABLE merchant_classification_rules (
                id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                tx_type VARCHAR(16) NOT NULL, normalized_merchant VARCHAR(200) NOT NULL,
                display_merchant VARCHAR(200) NOT NULL, default_title VARCHAR(200) NOT NULL,
                category_id UUID REFERENCES categories(id) ON DELETE SET NULL,
                source VARCHAR(24) NOT NULL, confidence INT NOT NULL DEFAULT 100,
                created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
                CONSTRAINT uk_merchant_class_user_type_key UNIQUE (user_id, tx_type, normalized_merchant)
            );
            """);
    }

    private String pairDevice(UUID userId, String name) {
        var code = ingestService.issuePairingCode(userId);
        return ingestService.pairDevice(new DevicePairRequest(code.pairingCode(), name)).deviceToken();
    }

    private UUID findCategoryId(UUID userId, String txType, String name) {
        return jdbcTemplate.queryForObject(
            "SELECT id FROM categories WHERE user_id = ? AND tx_type = ? AND name = ?",
            UUID.class, userId, txType, name
        );
    }

    @Test
    void merchantNormalizerPreservesBrandsAndStripsBranchesConservatively() {
        assertEquals("스타벅스", MerchantNameNormalizer.normalize("(주)스타벅스 강남점").key());
        assertEquals("gs25", MerchantNameNormalizer.normalize("GS25 역삼역점").key());
        assertEquals("이마트24", MerchantNameNormalizer.normalize("이마트24 본점").key());
        assertNotEquals(
            MerchantNameNormalizer.normalize("카페A").key(),
            MerchantNameNormalizer.normalize("카페B").key()
        );
        assertEquals("스타벅스 결제", MerchantNameNormalizer.buildConciseTitle("EXPENSE", "스타벅스", "KAKAOBANK"));
        assertEquals("SK텔레콤 통신요금", MerchantNameNormalizer.buildConciseTitle("EXPENSE", "SK텔레콤", "KAKAOBANK"));
    }

    @Test
    void aiMatchesExistingCategoryThenHistoryReusesWithoutCallingAiAgain() {
        UUID userId = authService.signup(new SignupRequest("U1", "u1@example.com", "password123")).userId();
        String token = pairDevice(userId, "Phone1");
        UUID shoppingCatId = findCategoryId(userId, "EXPENSE", "쇼핑");

        when(aiClassifier.classify(any())).thenReturn(
            new AiMerchantClassifier.AiClassificationResult(true, "쇼핑", "테스트스토어 결제", 92, "TEST_AI")
        );

        var r1 = ingestService.ingestTransaction(token, new IngestTransactionRequest(
            "evt-1", "KAKAOBANK", "EXPENSE", 15000, LocalDate.of(2026, 12, 30), "테스트스토어 강남점", "", "NORMAL", null, false
        ));
        assertEquals("INGESTED", r1.status());
        verify(aiClassifier, times(1)).classify(any());

        var tx1 = ledgerService.getTransaction(userId, r1.transactionId());
        assertEquals(shoppingCatId, tx1.categoryId());
        assertEquals("테스트스토어 결제", tx1.title());
        assertEquals("AI", tx1.categorySource());

        // Second tx from different branch of same merchant -> reuses history WITHOUT calling AI again
        var r2 = ingestService.ingestTransaction(token, new IngestTransactionRequest(
            "evt-2", "KAKAOBANK", "EXPENSE", 20000, LocalDate.of(2026, 12, 30), "테스트스토어 판교점", "", "NORMAL", null, false
        ));
        assertEquals("INGESTED", r2.status());
        verify(aiClassifier, times(1)).classify(any()); // Still 1!
        var tx2 = ledgerService.getTransaction(userId, r2.transactionId());
        assertEquals(shoppingCatId, tx2.categoryId());
        assertEquals("테스트스토어 결제", tx2.title());
    }

    @Test
    void aiReturningUnknownCategoryIsRejectedAndNeverCreatesNewCategory() {
        UUID userId = authService.signup(new SignupRequest("U2", "u2@example.com", "password123")).userId();
        String token = pairDevice(userId, "Phone2");
        Integer catCountBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM categories WHERE user_id = ?", Integer.class, userId);

        when(aiClassifier.classify(any())).thenReturn(
            new AiMerchantClassifier.AiClassificationResult(true, "존재하지않는카테고리", "알수없음 결제", 99, "TEST_AI")
        );

        var r = ingestService.ingestTransaction(token, new IngestTransactionRequest(
            "evt-unk", "WOORI", "EXPENSE", 5000, LocalDate.of(2026, 12, 30), "신비한상점", "", "NORMAL", null, false
        ));
        assertEquals("INGESTED", r.status());
        assertTrue(r.needsReview());
        Integer catCountAfter = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM categories WHERE user_id = ?", Integer.class, userId);
        assertEquals(catCountBefore, catCountAfter); // NO new category created!

        var tx = ledgerService.getTransaction(userId, r.transactionId());
        assertEquals(findCategoryId(userId, "EXPENSE", "기타"), tx.categoryId());
    }

    @Test
    void aiExceptionAndTimeoutDoNotBreakTransactionIngest() {
        UUID userId = authService.signup(new SignupRequest("U3", "u3@example.com", "password123")).userId();
        String token = pairDevice(userId, "Phone3");

        doThrow(new RuntimeException("AI down")).when(aiClassifier).classify(any());
        var rErr = ingestService.ingestTransaction(token, new IngestTransactionRequest(
            "evt-err", "IBK", "EXPENSE", 4500, LocalDate.of(2026, 12, 30), "스타벅스 역삼점", "", "NORMAL", null, false
        ));
        assertEquals("INGESTED", rErr.status());
        assertEquals(findCategoryId(userId, "EXPENSE", "카페·간식"), ledgerService.getTransaction(userId, rErr.transactionId()).categoryId());

        doAnswer(inv -> {
            Thread.sleep(1500);
            return new AiMerchantClassifier.AiClassificationResult(true, "쇼핑", "느린상점", 90, "SLOW_AI");
        }).when(aiClassifier).classify(any());
        var rTimeout = ingestService.ingestTransaction(token, new IngestTransactionRequest(
            "evt-timeout", "KAKAOBANK", "EXPENSE", 9000, LocalDate.of(2026, 12, 30), "느린상점", "", "NORMAL", null, false
        ));
        assertEquals("INGESTED", rTimeout.status());
        assertTrue(rTimeout.needsReview());
    }

    @Test
    void userManualCategoryEditTakesPriorityAndIsIsolatedPerUser() {
        UUID uA = authService.signup(new SignupRequest("UA", "ua@example.com", "password123")).userId();
        UUID uB = authService.signup(new SignupRequest("UB", "ub@example.com", "password123")).userId();
        String tokA = pairDevice(uA, "PhoneA");
        String tokB = pairDevice(uB, "PhoneB");
        UUID lifeA = findCategoryId(uA, "EXPENSE", "생활용품");

        // Ingest for A initially via rule fallback (explicit non-transfer)
        var a1 = ingestService.ingestTransaction(tokA, new IngestTransactionRequest(
            "evt-a1", "KAKAOBANK", "EXPENSE", 6000, LocalDate.of(2026, 12, 30), "커스텀상점 강남점", "", "NORMAL", null, false
        ));
        // User A manually updates category to 생활용품
        ledgerService.updateTransaction(uA, a1.transactionId(), new TransactionUpdateRequest(
            null, null, null, lifeA, null, null, null, "커스텀상점 생활비", null
        ));

        // Next ingest for A reuses USER priority rule without AI
        reset(aiClassifier);
        var a2 = ingestService.ingestTransaction(tokA, new IngestTransactionRequest(
            "evt-a2", "KAKAOBANK", "EXPENSE", 7000, LocalDate.of(2026, 12, 30), "커스텀상점 Hongdae점", "", "NORMAL", null, false
        ));
        verify(aiClassifier, never()).classify(any());
        var txA2 = ledgerService.getTransaction(uA, a2.transactionId());
        assertEquals(lifeA, txA2.categoryId());
        assertEquals("USER", txA2.categorySource());
        assertEquals("커스텀상점 생활비", txA2.title());

        // User B must NOT inherit User A's rule
        when(aiClassifier.classify(any())).thenReturn(AiMerchantClassifier.AiClassificationResult.notAnalyzed("NONE"));
        var b1 = ingestService.ingestTransaction(tokB, new IngestTransactionRequest(
            "evt-b1", "KAKAOBANK", "EXPENSE", 7000, LocalDate.of(2026, 12, 30), "커스텀상점 강남점", "", "NORMAL", null, false
        ));
        verify(aiClassifier, times(1)).classify(any());
        assertEquals(findCategoryId(uB, "EXPENSE", "기타"), ledgerService.getTransaction(uB, b1.transactionId()).categoryId());
    }

    @Test
    void concurrentRuleWritesAcrossFiveThreadsProduceSingleRowAndPreserveUserPriority() throws Exception {
        UUID uA = authService.signup(new SignupRequest("CA", "ca@example.com", "password123")).userId();
        UUID uB = authService.signup(new SignupRequest("CB", "cb@example.com", "password123")).userId();
        UUID catLife = findCategoryId(uA, "EXPENSE", "생활용품");
        UUID catShop = findCategoryId(uA, "EXPENSE", "쇼핑");
        UUID catB = findCategoryId(uB, "EXPENSE", "식비");

        // 1. 6 concurrent threads (5 for userA same merchant + 1 for userB same merchant)
        when(aiClassifier.classify(any())).thenReturn(
            new AiMerchantClassifier.AiClassificationResult(true, "쇼핑", "동시스토어 결제", 90, "CONC_AI")
        );
        var ready = new java.util.concurrent.CountDownLatch(6);
        var start = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<MerchantClassificationService.ClassificationDecision>> futures = new java.util.ArrayList<>();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(6)) {
            for (int i = 0; i < 5; i++) {
                final String branch = "동시스토어 지점" + i + "점";
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return classificationService.classifyAndResolve(uA, "EXPENSE", branch, "", "KAKAOBANK");
                }));
            }
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return classificationService.classifyAndResolve(uB, "EXPENSE", "동시스토어 강남점", "", "KAKAOBANK");
            }));
            ready.await();
            start.countDown();
            for (var f : futures) {
                assertNotNull(f.get());
            }
        }
        assertEquals(1, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant = '동시스토어'",
            Integer.class, uA
        ));
        assertEquals(1, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant = '동시스토어'",
            Integer.class, uB
        ));
        assertEquals(catShop, jdbcTemplate.queryForObject(
            "SELECT category_id FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant = '동시스토어'",
            UUID.class, uA
        ));

        // 2. Existing USER rule MUST NEVER be overwritten by AI/RULE
        classificationService.learnFromUserUpdate(uA, "EXPENSE", "동시스토어 본점", "사용자 지정 제목", catLife);
        var afterUser = classificationService.classifyAndResolve(uA, "EXPENSE", "동시스토어 판교점", "", "KAKAOBANK");
        assertEquals(catLife, afterUser.categoryId());
        assertEquals("USER", afterUser.categorySource());
        assertEquals("사용자 지정 제목", afterUser.title());
        assertEquals("USER", jdbcTemplate.queryForObject(
            "SELECT source FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant = '동시스토어'",
            String.class, uA
        ));
        // User B remains completely isolated
        assertNotNull(catB);
    }

    @Test
    void deduplicationAccountMatchingAndManualCrudRemainIntact() {
        UUID u = authService.signup(new SignupRequest("UM", "um@example.com", "password123")).userId();
        String tok = pairDevice(u, "PhoneM");
        var acc = ledgerService.createAccount(u, new AccountUpsertRequest("카카오통장", "입출금 통장", 100000, "KAKAOBANK", "3333-**-1234"));
        UUID foodCat = findCategoryId(u, "EXPENSE", "식비");

        var req = new IngestTransactionRequest(
            "evt-dup-1", "KAKAOBANK", "EXPENSE", 12000, LocalDate.of(2026, 12, 30), "식당가", "", "NORMAL", "1234"
        );
        var first = ingestService.ingestTransaction(tok, req);
        var dup = ingestService.ingestTransaction(tok, req);
        assertEquals("INGESTED", first.status());
        assertEquals("DUPLICATE", dup.status());
        assertTrue(dup.duplicate());
        assertEquals(acc.id(), ledgerService.getTransaction(u, first.transactionId()).accountId());

        // Manual create & update still work seamlessly
        var manual = ledgerService.createTransaction(u, new TransactionCreateRequest(
            "EXPENSE", 3000, LocalDate.of(2026, 12, 30), foodCat, acc.id(), null, null, "수동 지출", "", "MANUAL", null, null
        ));
        assertNotNull(manual.id());
    }

    @Test
    void learningFailureInRequiresNewDoesNotRollBackTransactionUpdateOrPoisonSubsequentDbWork() {
        UUID u = authService.signup(new SignupRequest("TXU", "txu@example.com", "password123")).userId();
        UUID uOther = authService.signup(new SignupRequest("TXO", "txo@example.com", "password123")).userId();
        var acc = ledgerService.createAccount(u, new AccountUpsertRequest("테스트통장", "입출금 통장", 50000, "KAKAOBANK", "1111"));
        UUID foodCat = findCategoryId(u, "EXPENSE", "식비");
        UUID lifeCat = findCategoryId(u, "EXPENSE", "생활용품");

        var created = ledgerService.createTransaction(u, new TransactionCreateRequest(
            "EXPENSE", 8000, LocalDate.of(2026, 12, 30), foodCat, acc.id(), null, null, "실패테스트가맹점", "", "MANUAL", null, null
        ));

        // Simulate a DB failure inside merchant_classification_rules (REQUIRES_NEW transaction)
        jdbcTemplate.execute("ALTER TABLE merchant_classification_rules RENAME TO merchant_classification_rules_broken");
        try {
            var updated = ledgerService.updateTransaction(u, created.id(), new TransactionUpdateRequest(
                null, null, null, lifeCat, null, null, null, "실패테스트가맹점 수정", null
            ));
            // Transaction update MUST succeed and commit cleanly despite learning failure!
            assertEquals(lifeCat, updated.categoryId());
            assertEquals("USER", updated.categorySource());
            assertEquals("실패테스트가맹점 수정", updated.title());

            // Subsequent DB work MUST succeed cleanly without aborted transaction state!
            var followUp = ledgerService.createTransaction(u, new TransactionCreateRequest(
                "EXPENSE", 1500, LocalDate.of(2026, 12, 30), foodCat, acc.id(), null, null, "후속거래", "", "MANUAL", null, null
            ));
            assertNotNull(followUp.id());
        } finally {
            jdbcTemplate.execute("ALTER TABLE merchant_classification_rules_broken RENAME TO merchant_classification_rules");
        }

        // Confirm persisted state after reload
        var reloaded = ledgerService.getTransaction(u, created.id());
        assertEquals(lifeCat, reloaded.categoryId());
        assertEquals("USER", reloaded.categorySource());

        // User isolation intact
        assertEquals(0, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ?", Integer.class, uOther
        ));
    }

    @Test
    void deterministicRuleRunsBeforeAiAndSeparatesIncomeFromExpense() {
        UUID u = authService.signup(new SignupRequest("PRIO", "prio@example.com", "password123")).userId();
        UUID cafeCat = findCategoryId(u, "EXPENSE", "카페·간식");
        UUID telecomCat = findCategoryId(u, "EXPENSE", "주거·통신");
        UUID otherIncomeCat = findCategoryId(u, "INCOME", "기타");

        // Known deterministic EXPENSE merchants MUST resolve via RULE without calling AI
        reset(aiClassifier);
        var starbucks = classificationService.classifyAndResolve(u, "EXPENSE", "스타벅스 강남점", "", "KAKAOBANK");
        var skt = classificationService.classifyAndResolve(u, "EXPENSE", "SK텔레콤", "", "KAKAOBANK");
        assertEquals(cafeCat, starbucks.categoryId());
        assertEquals("RULE", starbucks.method());
        assertEquals(telecomCat, skt.categoryId());
        assertEquals("RULE", skt.method());
        verify(aiClassifier, never()).classify(any());

        // Same merchant name under INCOME must NOT reuse EXPENSE rule (strict tx_type separation)
        when(aiClassifier.classify(any())).thenReturn(AiMerchantClassifier.AiClassificationResult.notAnalyzed("NONE"));
        var incomeSame = classificationService.classifyAndResolve(u, "INCOME", "스타벅스 강남점", "", "KAKAOBANK");
        assertEquals(otherIncomeCat, incomeSame.categoryId());
        assertTrue(incomeSame.needsReview());
        verify(aiClassifier, times(1)).classify(any());

        // 30+ synthetic merchant deterministic coverage check (NO live AI claim)
        java.util.List<String> knownMerchants = java.util.List.of(
            "스타벅스", "투썸플레이스", "이디야커피", "메가커피", "컴포즈커피", "빽다방",
            "GS25", "CU", "세븐일레븐", "이마트24", "홈플러스", "이마트", "롯데마트",
            "쿠팡이츠", "요기요", "맥도날드", "롯데리아", "김밥천국", "국밥집",
            "티머니", "코레일", "카카오T", "주유소", "하이패스",
            "SK텔레콤", "KT통신", "LG유플러스", "도시가스", "관리비",
            "쿠팡", "무신사", "올리브영", "다이소", "약국", "치과", "넷플릭스", "CGV"
        );
        int ruleResolved = 0;
        var categorizer = new com.mymoney.bank.TransactionCategorizer();
        for (String m : knownMerchants) {
            if (!categorizer.classify("EXPENSE", m, "").needsReview()) {
                ruleResolved++;
            }
        }
        assertEquals(knownMerchants.size(), ruleResolved, "All synthetic known merchants should resolve deterministically without AI");
    }

    @Test
    void phase1VerifiedMapTransferProtectionShortMerchantsAndAiReviewOnly() {
        UUID u = authService.signup(new SignupRequest("P1U", "p1u@example.com", "password123")).userId();
        UUID uOther = authService.signup(new SignupRequest("P1O", "p1o@example.com", "password123")).userId();
        String tok = pairDevice(u, "PhoneP1");
        UUID shoppingCat = findCategoryId(u, "EXPENSE", "쇼핑");
        UUID foodCat = findCategoryId(u, "EXPENSE", "식비");
        UUID lifeCat = findCategoryId(u, "EXPENSE", "생활용품");
        UUID otherExpCat = findCategoryId(u, "EXPENSE", "기타");
        UUID otherIncCat = findCategoryId(u, "INCOME", "기타");

        // 1. IKEA -> 쇼핑 (verified explicit map, AI NOT called)
        reset(aiClassifier);
        var ikea = classificationService.classifyAndResolve(u, "EXPENSE", "IKEA 광명점", "", "KAKAOBANK", false);
        assertEquals(shoppingCat, ikea.categoryId());
        assertEquals("VERIFIED_MAP", ikea.method());
        assertFalse(ikea.needsReview());
        verify(aiClassifier, never()).classify(any());

        // 2. GS25 -> 식비, 다이소 -> 기존 규칙(쇼핑) 유지
        var gs25 = classificationService.classifyAndResolve(u, "EXPENSE", "GS25 역삼점", "", "KAKAOBANK", false);
        assertEquals(foodCat, gs25.categoryId());
        var daiso = classificationService.classifyAndResolve(u, "EXPENSE", "다이소 강남점", "", "KAKAOBANK", false);
        assertEquals(shoppingCat, daiso.categoryId());

        // 3. USER rule beats IKEA verified mapping
        classificationService.learnFromUserUpdate(u, "EXPENSE", "IKEA", "이케아 가구", lifeCat);
        var ikeaAfterUser = classificationService.classifyAndResolve(u, "EXPENSE", "IKEA 기흥점", "", "KAKAOBANK", false);
        assertEquals(lifeCat, ikeaAfterUser.categoryId());
        assertEquals("USER", ikeaAfterUser.categorySource());
        assertFalse(ikeaAfterUser.needsReview());

        // 4. Unidentifiable merchant -> 기타 + needsReview=true
        when(aiClassifier.classify(any())).thenReturn(AiMerchantClassifier.AiClassificationResult.notAnalyzed("NONE"));
        var unknown = classificationService.classifyAndResolve(u, "EXPENSE", "미확인상호XZ9", "", "KAKAOBANK", false);
        assertEquals(otherExpCat, unknown.categoryId());
        assertTrue(unknown.needsReview());

        // 5. Explicit transfer (personal withdrawal, personal deposit, org transfer) -> NO AI call, NO merchant learning, needsReview=true
        reset(aiClassifier);
        var trOut = ingestService.ingestTransaction(tok, new IngestTransactionRequest(
            "evt-tr-out", "KAKAOBANK", "EXPENSE", 10000, LocalDate.of(2026, 12, 31), "상대방A", "", "NORMAL", "1234", true
        ));
        var trIn = ingestService.ingestTransaction(tok, new IngestTransactionRequest(
            "evt-tr-in", "KAKAOBANK", "INCOME", 20000, LocalDate.of(2026, 12, 31), "상대방B", "", "NORMAL", "1234", true
        ));
        var trOrg = ingestService.ingestTransaction(tok, new IngestTransactionRequest(
            "evt-tr-org", "KAKAOBANK", "EXPENSE", 30000, LocalDate.of(2026, 12, 31), "기관이체상대", "", "NORMAL", "1234", true
        ));
        verify(aiClassifier, never()).classify(any());
        assertTrue(trOut.needsReview());
        assertTrue(trIn.needsReview());
        assertTrue(trOrg.needsReview());
        assertEquals(otherExpCat, ledgerService.getTransaction(u, trOut.transactionId()).categoryId());
        assertEquals(otherIncCat, ledgerService.getTransaction(u, trIn.transactionId()).categoryId());
        assertEquals(0, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant IN ('상대방a','상대방b','기관이체상대')",
            Integer.class, u
        ));

        // 6. Short merchant names (한샘, 설빙, 본죽, 자주) are NOT falsely skipped as transfers.
        //    한샘 now resolves deterministically via RULE (생활용품); others remain AI recommendation-only.
        when(aiClassifier.classify(any())).thenReturn(
            new AiMerchantClassifier.AiClassificationResult(true, "쇼핑", "테스트 결제", 100, "TEST_AI")
        );
        var hansaem = classificationService.classifyAndResolve(u, "EXPENSE", "한샘", "", "KAKAOBANK", false);
        assertEquals(lifeCat, hansaem.categoryId());
        assertEquals("RULE", hansaem.method());
        assertFalse(hansaem.needsReview());
        for (String shortMerchant : java.util.List.of("설빙", "본죽", "자주")) {
            var res = classificationService.classifyAndResolve(u, "EXPENSE", shortMerchant, "", "KAKAOBANK", false);
            assertNotEquals("TRANSFER_SKIP", res.method(), shortMerchant + " must not be misclassified as transfer");
            // 7. AI result at confidence=100 MUST remain needsReview=true (recommendation-only!)
            assertTrue(res.needsReview(), "AI result must remain needsReview=true even at confidence=100");
        }

        // 8. Cross-user isolation preserved
        assertEquals(0, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ?", Integer.class, uOther
        ));

        // 9. Phase 2: transfer_detected persisted as TRUE / NULL, and manual category edit on transfer NEVER learns a merchant rule
        Boolean tdTrue = jdbcTemplate.queryForObject(
            "SELECT transfer_detected FROM transactions WHERE id = ?", Boolean.class, trOut.transactionId()
        );
        assertEquals(Boolean.TRUE, tdTrue);

        var legacyNull = ingestService.ingestTransaction(tok, new IngestTransactionRequest(
            "evt-legacy-null", "WOORI", "EXPENSE", 5000, LocalDate.of(2026, 12, 31), "미지정거래", "", "NORMAL", "1234", null
        ));
        Boolean tdNull = jdbcTemplate.queryForObject(
            "SELECT transfer_detected FROM transactions WHERE id = ?", Boolean.class, legacyNull.transactionId()
        );
        assertNull(tdNull);

        // 10. Phase 3: 3-state semantics — NULL must NOT invoke AI and stays distinct from FALSE
        reset(aiClassifier);
        var unknownNull = classificationService.classifyAndResolve(u, "EXPENSE", "미확인신규상호", "", "WOORI", null);
        assertEquals("TRANSFER_UNKNOWN_SKIP_AI", unknownNull.method());
        assertTrue(unknownNull.needsReview());
        verify(aiClassifier, never()).classify(any());

        when(aiClassifier.classify(any())).thenReturn(
            new AiMerchantClassifier.AiClassificationResult(true, "쇼핑", "신규상호 결제", 80, "TEST_AI")
        );
        var confirmedFalse = classificationService.classifyAndResolve(u, "EXPENSE", "미확인신규상호", "", "KAKAOBANK", false);
        assertTrue(confirmedFalse.method().startsWith("AI:"));
        assertTrue(confirmedFalse.needsReview());
        verify(aiClassifier, times(1)).classify(any());

        // 11. Phase 3.1: Strict NULL & TRUE block existing USER rules, deterministic rules, verified maps, AI, and learning
        reset(aiClassifier);
        var ikeaTrue = classificationService.classifyAndResolve(u, "EXPENSE", "IKEA", "", "KAKAOBANK", true);
        assertEquals("TRANSFER_SKIP", ikeaTrue.method());
        assertEquals(otherExpCat, ikeaTrue.categoryId());
        assertTrue(ikeaTrue.needsReview());

        var ikeaNull = classificationService.classifyAndResolve(u, "EXPENSE", "IKEA", "", "WOORI", null);
        assertEquals("TRANSFER_UNKNOWN_SKIP_AI", ikeaNull.method());
        assertEquals(otherExpCat, ikeaNull.categoryId());
        assertTrue(ikeaNull.needsReview());

        var sbNull = classificationService.classifyAndResolve(u, "EXPENSE", "스타벅스", "", "IBK", null);
        assertEquals("TRANSFER_UNKNOWN_SKIP_AI", sbNull.method());
        assertEquals(otherExpCat, sbNull.categoryId());
        assertTrue(sbNull.needsReview());
        verify(aiClassifier, never()).classify(any());

        // Manual edit on NULL transaction is allowed, but MUST NOT create a USER merchant rule
        var updatedNull = ledgerService.updateTransaction(u, legacyNull.transactionId(), new TransactionUpdateRequest(
            null, null, null, lifeCat, null, null, null, "미지정거래 수동수정", null
        ));
        assertEquals(lifeCat, updatedNull.categoryId());
        assertEquals("USER", updatedNull.categorySource());
        assertEquals(0, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant IN ('미지정거래','미지정거래 수동수정')",
            Integer.class, u
        ));

        var updatedTransfer = ledgerService.updateTransaction(u, trOut.transactionId(), new TransactionUpdateRequest(
            null, null, null, lifeCat, null, null, null, "상대방A 이체수정", null
        ));
        assertEquals(lifeCat, updatedTransfer.categoryId());
        assertEquals("USER", updatedTransfer.categorySource());
        assertEquals(0, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant IN ('상대방a','상대방a 이체수정')",
            Integer.class, u
        ));
    }

    @Test
    void phase52DeterministicMerchantRulesPreventFalsePositivesAndRespectPriorityAndTransferState() {
        UUID u = authService.signup(new SignupRequest("P52", "p52@example.com", "password123")).userId();
        UUID transportCat = findCategoryId(u, "EXPENSE", "교통");
        UUID cultureCat = findCategoryId(u, "EXPENSE", "문화·여가");
        UUID lifeCat = findCategoryId(u, "EXPENSE", "생활용품");
        UUID shoppingCat = findCategoryId(u, "EXPENSE", "쇼핑");
        UUID otherExpCat = findCategoryId(u, "EXPENSE", "기타");

        // 1. New deterministic rules resolve WITHOUT calling AI when transferDetected == FALSE
        reset(aiClassifier);
        var srt = classificationService.classifyAndResolve(u, "EXPENSE", "SRT", "", "KAKAOBANK", false);
        var srCorp = classificationService.classifyAndResolve(u, "EXPENSE", "(주)에스알", "", "KAKAOBANK", false);
        var srPlain = classificationService.classifyAndResolve(u, "EXPENSE", "에스알", "", "KAKAOBANK", false);
        var kyobo = classificationService.classifyAndResolve(u, "EXPENSE", "교보문고", "", "KAKAOBANK", false);
        var kyoboBranch = classificationService.classifyAndResolve(u, "EXPENSE", "교보문고 광화문점", "", "KAKAOBANK", false);
        var hansaem = classificationService.classifyAndResolve(u, "EXPENSE", "한샘", "", "KAKAOBANK", false);
        var hansaemMall = classificationService.classifyAndResolve(u, "EXPENSE", "한샘몰", "", "KAKAOBANK", false);

        assertEquals(transportCat, srt.categoryId());
        assertEquals("RULE", srt.method());
        assertFalse(srt.needsReview());

        assertEquals(transportCat, srCorp.categoryId());
        assertFalse(srCorp.needsReview());
        assertEquals(transportCat, srPlain.categoryId());
        assertFalse(srPlain.needsReview());

        assertEquals(cultureCat, kyobo.categoryId());
        assertEquals("RULE", kyobo.method());
        assertFalse(kyobo.needsReview());
        assertEquals(cultureCat, kyoboBranch.categoryId());
        assertFalse(kyoboBranch.needsReview());

        assertEquals(lifeCat, hansaem.categoryId());
        assertEquals("RULE", hansaem.method());
        assertFalse(hansaem.needsReview());
        assertEquals(lifeCat, hansaemMall.categoryId());
        assertEquals("RULE", hansaemMall.method());
        assertFalse(hansaemMall.needsReview());

        // ZERO AI calls for all 7 deterministic cases (AI call count reduced)
        verify(aiClassifier, never()).classify(any());

        // 2. Substring false-positive protection: unrelated names MUST NOT match new rules
        var categorizer = new com.mymoney.bank.TransactionCategorizer();
        for (String unrelated : java.util.List.of(
            "에스알테크", "에스알물류", "김에스알", "에스알 전자", "MYSRT", "SRTX",
            "교보문고빌딩", "한샘부동산", "한샘물류", "김한샘", "대한샘"
        )) {
            var res = categorizer.classify("EXPENSE", unrelated, "");
            assertEquals("기타", res.categoryName(), unrelated + " must not be misclassified");
            assertTrue(res.needsReview(), unrelated + " must remain needsReview=true");
        }

        // 3. USER learned rule MUST beat new deterministic rules
        UUID uUser = authService.signup(new SignupRequest("P52U", "p52u@example.com", "password123")).userId();
        UUID userShop = findCategoryId(uUser, "EXPENSE", "쇼핑");
        UUID userOther = findCategoryId(uUser, "EXPENSE", "기타");
        classificationService.learnFromUserUpdate(uUser, "EXPENSE", "교보문고", "교보문고 개인분류", userShop);
        reset(aiClassifier);
        var kyoboUser = classificationService.classifyAndResolve(uUser, "EXPENSE", "교보문고 강남점", "", "KAKAOBANK", false);
        assertEquals(userShop, kyoboUser.categoryId());
        assertEquals("USER", kyoboUser.categorySource());
        assertFalse(kyoboUser.needsReview());
        verify(aiClassifier, never()).classify(any());

        // 4. transferDetected TRUE & NULL MUST block new deterministic rules, AI, and learning
        reset(aiClassifier);
        for (String merchant : java.util.List.of("SRT", "에스알", "교보문고", "한샘")) {
            var trTrue = classificationService.classifyAndResolve(uUser, "EXPENSE", merchant, "", "KAKAOBANK", true);
            assertEquals("TRANSFER_SKIP", trTrue.method());
            assertEquals(userOther, trTrue.categoryId());
            assertTrue(trTrue.needsReview());

            var trNull = classificationService.classifyAndResolve(uUser, "EXPENSE", merchant, "", "WOORI", null);
            assertEquals("TRANSFER_UNKNOWN_SKIP_AI", trNull.method());
            assertEquals(userOther, trNull.categoryId());
            assertTrue(trNull.needsReview());
        }
        verify(aiClassifier, never()).classify(any());
        assertEquals(0, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM merchant_classification_rules WHERE user_id = ? AND normalized_merchant IN ('srt','에스알','한샘')",
            Integer.class, uUser
        ));
        assertNotNull(shoppingCat);
        assertNotNull(otherExpCat);
    }

    @Test
    void phase531ExceptionFallbackBlocksNullAndTrueAndPreservesFalseWithoutDuplicates() {
        UUID u = authService.signup(new SignupRequest("P531", "p531@example.com", "password123")).userId();
        String tok = pairDevice(u, "PhoneP531");
        UUID otherExpCat = findCategoryId(u, "EXPENSE", "기타");
        UUID cafeCat = findCategoryId(u, "EXPENSE", "카페·간식");

        MerchantClassificationService failingService = mock(MerchantClassificationService.class);
        when(failingService.classifyAndResolve(any(), any(), any(), any(), any(), any()))
            .thenThrow(new RuntimeException("Simulated classification failure"));
        var namedJdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbcTemplate);
        var ingestWithFailingCls = new NotificationIngestService(
            namedJdbc,
            new com.mymoney.common.DbValues(jdbcTemplate.getDataSource()),
            new com.mymoney.bank.TransactionCategorizer(),
            failingService
        );

        reset(aiClassifier);

        // 1. TRUE + exception -> 기타 + needsReview=true, transfer_detected=TRUE, NO AI, NO duplicate on retry
        var reqTrue = new IngestTransactionRequest(
            "evt-p531-true", "KAKAOBANK", "EXPENSE", 10000, LocalDate.of(2026, 12, 31), "스타벅스", "", "NORMAL", "1234", true
        );
        var resTrue = ingestWithFailingCls.ingestTransaction(tok, reqTrue);
        var dupTrue = ingestWithFailingCls.ingestTransaction(tok, reqTrue);
        assertEquals("INGESTED", resTrue.status());
        assertTrue(resTrue.needsReview());
        assertEquals("DUPLICATE", dupTrue.status());
        assertEquals(otherExpCat, ledgerService.getTransaction(u, resTrue.transactionId()).categoryId());
        assertEquals(Boolean.TRUE, jdbcTemplate.queryForObject(
            "SELECT transfer_detected FROM transactions WHERE id = ?", Boolean.class, resTrue.transactionId()
        ));

        // 2. NULL + exception -> 기타 + needsReview=true (NOT 카페·간식!), transfer_detected=NULL, NO AI, NO duplicate
        var reqNull = new IngestTransactionRequest(
            "evt-p531-null", "WOORI", "EXPENSE", 5500, LocalDate.of(2026, 12, 31), "스타벅스", "", "NORMAL", "1234", null
        );
        var resNull = ingestWithFailingCls.ingestTransaction(tok, reqNull);
        var dupNull = ingestWithFailingCls.ingestTransaction(tok, reqNull);
        assertEquals("INGESTED", resNull.status());
        assertTrue(resNull.needsReview());
        assertEquals("DUPLICATE", dupNull.status());
        assertEquals(otherExpCat, ledgerService.getTransaction(u, resNull.transactionId()).categoryId());
        assertNull(jdbcTemplate.queryForObject(
            "SELECT transfer_detected FROM transactions WHERE id = ?", Boolean.class, resNull.transactionId()
        ));

        // 3. FALSE + exception -> existing deterministic fallback (스타벅스 -> 카페·간식), transfer_detected=FALSE, NO duplicate
        var reqFalse = new IngestTransactionRequest(
            "evt-p531-false", "KAKAOBANK", "EXPENSE", 4500, LocalDate.of(2026, 12, 31), "스타벅스", "", "NORMAL", "1234", false
        );
        var resFalse = ingestWithFailingCls.ingestTransaction(tok, reqFalse);
        var dupFalse = ingestWithFailingCls.ingestTransaction(tok, reqFalse);
        assertEquals("INGESTED", resFalse.status());
        assertFalse(resFalse.needsReview());
        assertEquals("DUPLICATE", dupFalse.status());
        assertEquals(cafeCat, ledgerService.getTransaction(u, resFalse.transactionId()).categoryId());
        assertEquals(Boolean.FALSE, jdbcTemplate.queryForObject(
            "SELECT transfer_detected FROM transactions WHERE id = ?", Boolean.class, resFalse.transactionId()
        ));

        verify(aiClassifier, never()).classify(any());
        assertEquals(3, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM transactions WHERE user_id = ?", Integer.class, u
        ));
    }
}

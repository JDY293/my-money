package com.mymoney.bank;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class BankIntegrationUnitTest {

    @Test
    void encryptsAndDecryptsTokensWithAes256GcmAndDetectsTampering() {
        TokenCryptoService crypto = new TokenCryptoService("unit-test-encryption-secret-key-32-bytes");
        String plaintext = "kftc-access-token-secret-value";
        String enc1 = crypto.encrypt(plaintext);
        String enc2 = crypto.encrypt(plaintext);

        assertNotNull(enc1);
        assertNotEquals(plaintext, enc1);
        assertNotEquals(enc1, enc2, "Random IV must produce distinct ciphertexts");
        assertEquals(plaintext, crypto.decrypt(enc1));
        assertEquals(plaintext, crypto.decrypt(enc2));

        // Tampered ciphertext must fail authentication tag check
        char last = enc1.charAt(enc1.length() - 2);
        String tampered = enc1.substring(0, enc1.length() - 2) + (last == 'A' ? 'B' : 'A') + enc1.charAt(enc1.length() - 1);
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(tampered));
    }

    @Test
    void categorizesKoreanMerchantsAndFlagsUncertainTransactions() {
        TransactionCategorizer cat = new TransactionCategorizer();

        var cafe = cat.classify("EXPENSE", "스타벅스 강남점", "");
        assertEquals("카페·간식", cafe.categoryName());
        assertFalse(cafe.needsReview());
        assertTrue(cafe.confidence() >= 80);

        var salary = cat.classify("INCOME", "주식회사 OO 급여", "12월");
        assertEquals("월급", salary.categoryName());
        assertFalse(salary.needsReview());

        var unknown = cat.classify("EXPENSE", "알수없는상점", "");
        assertEquals("기타", unknown.categoryName());
        assertTrue(unknown.needsReview(), "Uncertain merchant must be marked for user review");
    }

    @Test
    void fallbackHashDoesNotCollideOnSameDateAndAmountWithDifferentCounterparty() {
        String h1 = BankSyncService.buildFallbackTxHash("KAKAOBANK", "acc1", "2026-12-28 12:00", 5000, "EXPENSE", "스타벅스", 100000L);
        String h2 = BankSyncService.buildFallbackTxHash("KAKAOBANK", "acc1", "2026-12-28 12:00", 5000, "EXPENSE", "GS25", 95000L);
        String h1Repeat = BankSyncService.buildFallbackTxHash("KAKAOBANK", "acc1", "2026-12-28 12:00", 5000, "EXPENSE", "스타벅스", 100000L);

        assertEquals(h1, h1Repeat);
        assertNotEquals(h1, h2);
    }

    @Test
    void buildsOfficialKftcAuthorizeUrlUsingTestbedByDefault() {
        KftcOpenBankingAdapter adapter = new KftcOpenBankingAdapter(
            "https://testapi.openbanking.or.kr",
            "test-client-id",
            "test-client-secret",
            "http://localhost:8080/api/banks/oauth/callback"
        );
        assertTrue(adapter.isTestbed());
        assertFalse(adapter.isMock());
        String url = adapter.buildAuthorizationUrl(UUID.randomUUID(), "KAKAOBANK", "state123");
        assertTrue(url.startsWith("https://testapi.openbanking.or.kr/oauth/2.0/authorize"));
        assertTrue(url.contains("client_id=test-client-id"));
        assertTrue(url.contains("state=state123"));
    }
}

package com.mymoney.classification;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 거래처명 정규화 유틸리티.
 * - 과도한 정규화로 서로 다른 거래처가 합쳐지지 않도록 보수적으로 처리한다.
 * - 브랜드명에 포함된 숫자(예: GS25, 이마트24)는 보존한다.
 * - 지점명은 공백으로 구분된 "~점" 접미사만 제거한다.
 */
public final class MerchantNameNormalizer {
    private static final Pattern CORP_WRAPPER = Pattern.compile("(\\(주\\)|주식회사|㈜|\\(유\\)|유한회사)");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern BRANCH_SUFFIX = Pattern.compile("\\s+[가-힣a-zA-Z0-9]{1,12}점$");
    private static final Pattern TELECOM_PATTERN = Pattern.compile("(skt|sk텔레콤|kt통신|kt요금|lg유플러스|lgu\\+|통신요금)");
    private static final int MAX_LENGTH = 200;

    private MerchantNameNormalizer() {}

    public record NormalizedMerchant(String key, String displayName) {}

    public static NormalizedMerchant normalize(String raw) {
        if (raw == null) {
            return new NormalizedMerchant("", "");
        }
        String cleaned = CORP_WRAPPER.matcher(raw).replaceAll(" ");
        cleaned = MULTI_SPACE.matcher(cleaned).replaceAll(" ").trim();
        if (cleaned.isEmpty()) {
            return new NormalizedMerchant("", "");
        }
        // Strip branch suffix only when separated by whitespace (e.g. "스타벅스 강남점" -> "스타벅스")
        String withoutBranch = BRANCH_SUFFIX.matcher(cleaned).replaceAll("").trim();
        if (!withoutBranch.isEmpty() && withoutBranch.length() >= 2) {
            cleaned = withoutBranch;
        }
        String display = truncate(cleaned, MAX_LENGTH);
        String key = truncate(cleaned.toLowerCase(Locale.ROOT), MAX_LENGTH);
        return new NormalizedMerchant(key, display);
    }

    /**
     * 거래처 기반의 간결한 거래내용을 생성한다.
     * 상품 단위 구매 내역은 추측하지 않는다.
     */
    public static String buildConciseTitle(String txType, String displayMerchant, String bankCode) {
        if (displayMerchant == null || displayMerchant.isBlank()) {
            return (bankCode == null || bankCode.isBlank()) ? "알림 거래" : bankCode + " 알림 거래";
        }
        String m = displayMerchant.trim();
        if ("INCOME".equals(txType)) {
            return truncate(m + " 입금", MAX_LENGTH);
        }
        String lower = m.toLowerCase(Locale.ROOT);
        if (TELECOM_PATTERN.matcher(lower).find()) {
            return truncate(m.contains("통신요금") ? m : m + " 통신요금", MAX_LENGTH);
        }
        if (m.endsWith("결제") || m.endsWith("요금") || m.endsWith("이체")) {
            return truncate(m, MAX_LENGTH);
        }
        return truncate(m + " 결제", MAX_LENGTH);
    }

    private static String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}

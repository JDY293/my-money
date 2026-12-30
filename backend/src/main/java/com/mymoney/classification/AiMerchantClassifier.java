package com.mymoney.classification;

import java.util.List;

/**
 * 거래처 업종 분석용 AI 분류기 인터페이스 (추후 무료/로컬 LLM 교체 가능).
 * - 금융 알림 원문, 계좌번호, 사용자 식별정보, 인증 토큰은 절대 전달하지 않는다.
 * - 전달되는 정보는 txType, normalizedMerchant, 해당 사용자의 등록 카테고리명 목록뿐이다.
 */
public interface AiMerchantClassifier {

    record AiClassificationRequest(
        String txType,
        String normalizedMerchant,
        List<String> availableCategoryNames
    ) {}

    record AiClassificationResult(
        boolean analyzed,
        String suggestedCategoryName,
        String suggestedTitle,
        int confidence,
        String provider
    ) {
        public static AiClassificationResult notAnalyzed(String provider) {
            return new AiClassificationResult(false, null, null, 0, provider);
        }
    }

    AiClassificationResult classify(AiClassificationRequest request);
}

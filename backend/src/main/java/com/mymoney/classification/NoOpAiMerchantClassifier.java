package com.mymoney.classification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 기본 AI 미연결 구현체.
 * - 유료 API를 임의로 호출하지 않는다.
 * - 실제 AI 모델이 연결되지 않은 상태를 AI 분석 완료로 허위 표시하지 않는다.
 */
@Component
@ConditionalOnProperty(name = "app.classification.provider", havingValue = "none", matchIfMissing = true)
public class NoOpAiMerchantClassifier implements AiMerchantClassifier {
    @Override
    public AiClassificationResult classify(AiClassificationRequest request) {
        return AiClassificationResult.notAnalyzed("NONE");
    }
}

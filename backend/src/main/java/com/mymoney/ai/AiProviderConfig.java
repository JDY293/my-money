package com.mymoney.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AI Provider 설정 검증 구성.
 * - app.ai.provider 및 app.classification.provider 값을 기동 시 엄격 검증한다.
 * - 미지원 또는 미활성 예약 Provider(gemini 등)는 조용히 fallback 하지 않고 fail-fast 한다.
 */
@Configuration
public class AiProviderConfig {

    public record AiProviderProperties(
        AiProviderId globalProvider,
        AiProviderId classificationProvider,
        long timeoutMs
    ) {}

    @Bean
    public AiProviderProperties aiProviderProperties(
        @Value("${app.ai.provider:none}") String globalProvider,
        @Value("${app.classification.provider:none}") String classificationProvider,
        @Value("${app.ai.timeout-ms:5000}") long timeoutMs
    ) {
        AiProviderId globalId = AiProviderId.parseAndValidateEnabled(globalProvider);
        AiProviderId classId = AiProviderId.parseAndValidateEnabled(classificationProvider);
        return new AiProviderProperties(globalId, classId, Math.max(100L, timeoutMs));
    }
}

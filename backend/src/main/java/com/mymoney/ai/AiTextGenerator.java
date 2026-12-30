package com.mymoney.ai;

/**
 * 일반 텍스트 생성 기능 인터페이스 (향후 확장용, 현재 기본 NoOp).
 * - 민감 금융정보·인증토큰·계좌번호를 프롬프트에 포함해서는 안 된다.
 */
public interface AiTextGenerator {

    record TextGenerationRequest(String systemPrompt, String userPrompt) {}

    record TextGenerationResult(boolean generated, String text, String provider) {
        public static TextGenerationResult notGenerated(String provider) {
            return new TextGenerationResult(false, null, provider);
        }
    }

    TextGenerationResult generate(TextGenerationRequest request);
}

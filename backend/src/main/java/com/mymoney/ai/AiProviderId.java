package com.mymoney.ai;

import java.util.Locale;

/**
 * 지원/예약된 AI Provider 식별자.
 * - 기본값: NONE (비활성)
 * - 현재 실제 구현됨: OLLAMA (로컬 loopback 전용)
 * - 향후 확장 예약: GEMINI (약관·법률 검토 미완료로 활성화 차단)
 * 지원하지 않거나 미구현인 Provider 설정 시 조용히 다른 Provider로 전환하지 않고 예외를 발생시킨다.
 */
public enum AiProviderId {
    NONE,
    OLLAMA,
    GEMINI;

    public static AiProviderId parseAndValidateEnabled(String raw) {
        String normalized = (raw == null || raw.isBlank())
            ? "none"
            : raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "none" -> NONE;
            case "ollama" -> OLLAMA;
            case "gemini" -> throw new IllegalStateException(
                "AI provider 'gemini' is reserved for future expansion and is not enabled."
            );
            default -> throw new IllegalStateException(
                "Unsupported AI provider configured: '" + normalized + "'. Allowed values: none, ollama."
            );
        };
    }
}

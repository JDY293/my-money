package com.mymoney.notification;

import java.util.List;
import java.util.UUID;

/**
 * 은행 알림에서 추출한 마스킹 계좌번호와 자산·계좌 관리에 등록된 계좌번호를 안전하게 비교하는 유틸리티.
 * - 공백, 하이픈 등 구분자를 제거하고 숫자 및 '*' 마스킹 문자만 비교한다.
 * - 단순히 마지막 몇 자리만 비교해 오연결하지 않는다.
 * - 동일 은행 코드, 활성 상태, 사용자 소유 조건 하에서 유일하게 1건만 매칭될 때만 자동 연결한다.
 * - 로그에 계좌번호 원문이나 마스킹 값을 출력하지 않는다.
 */
public final class AccountNumberMatcher {
    private static final int MIN_VISIBLE_DIGITS = 4;

    private AccountNumberMatcher() {}

    public record CandidateAccount(
        UUID id,
        String bankCode,
        String maskedAccountNumber,
        boolean isActive
    ) {}

    public enum MatchStatus {
        MATCHED,
        UNMATCHED,
        AMBIGUOUS
    }

    public record MatchResult(
        MatchStatus status,
        UUID matchedAccountId
    ) {
        public static MatchResult matched(UUID accountId) {
            return new MatchResult(MatchStatus.MATCHED, accountId);
        }
        public static MatchResult unmatched() {
            return new MatchResult(MatchStatus.UNMATCHED, null);
        }
        public static MatchResult ambiguous() {
            return new MatchResult(MatchStatus.AMBIGUOUS, null);
        }
    }

    /**
     * 공백/하이픈 등 형식 구분자를 제거하고 숫자와 '*'만 남긴다.
     * 허용되지 않는 문자가 포함되어 있거나 유효 숫자가 없으면 null을 반환한다.
     */
    public static String normalize(String raw) {
        if (raw == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= '0' && ch <= '9') {
                sb.append(ch);
            } else if (ch == '*') {
                sb.append('*');
            } else if (ch == '-' || ch == ' ' || ch == '\t' || ch == '_' || ch == '.' || ch == '/') {
                // ignore separators
            } else {
                return null;
            }
        }
        String normalized = sb.toString();
        return countDigits(normalized) == 0 ? null : normalized;
    }

    public static int countDigits(String normalized) {
        if (normalized == null) return 0;
        int count = 0;
        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            if (ch >= '0' && ch <= '9') count++;
        }
        return count;
    }

    /**
     * 등록된 계좌번호와 알림 마스킹 힌트가 충분히 일치하는지 판별한다.
     * 1) 알림 힌트에 최소 4개의 숫자가 있어야 한다.
     * 2) 길이가 같은 경우: 모든 자리에서 양쪽이 숫자면 반드시 같아야 하며,
     *    힌트에 보이는 모든 숫자가 등록 계좌의 같은 위치 숫자와 일치해야 한다.
     * 3) 길이가 다른 경우(부분 접미사 힌트): 힌트에 '*'가 없거나 연속 접미사 형태이고
     *    등록 계좌보다 짧으며 최소 4자리 숫자 접미사가 정확히 일치할 때만 true를 반환한다.
     *    (후보가 2개 이상이면 findUniqueMatch가 AMBIGUOUS로 차단한다.)
     */
    public static boolean matches(String registeredRaw, String hintRaw) {
        String reg = normalize(registeredRaw);
        String hint = normalize(hintRaw);
        if (reg == null || hint == null) return false;
        if (countDigits(hint) < MIN_VISIBLE_DIGITS || countDigits(reg) < MIN_VISIBLE_DIGITS) {
            return false;
        }

        if (reg.length() == hint.length()) {
            int matchedDigits = 0;
            for (int i = 0; i < reg.length(); i++) {
                char rc = reg.charAt(i);
                char hc = hint.charAt(i);
                if (rc != '*' && hc != '*') {
                    if (rc != hc) return false;
                    matchedDigits++;
                } else if (hc != '*' && rc == '*') {
                    // Hint reveals a digit where registered account is masked -> cannot safely confirm that digit
                    return false;
                }
            }
            return matchedDigits >= MIN_VISIBLE_DIGITS;
        }

        // Different lengths: only allow masked-suffix or exact-suffix matching when hint is shorter than reg
        if (hint.length() < reg.length() && !hint.contains("*")) {
            return reg.endsWith(hint) && countDigits(hint) >= MIN_VISIBLE_DIGITS;
        }

        // If hint is shorter and contains '*', align at end and verify every visible digit matches strictly
        if (hint.length() < reg.length() && hint.contains("*")) {
            int offset = reg.length() - hint.length();
            int matchedDigits = 0;
            for (int i = 0; i < hint.length(); i++) {
                char rc = reg.charAt(offset + i);
                char hc = hint.charAt(i);
                if (hc != '*') {
                    if (rc == '*' || rc != hc) return false;
                    matchedDigits++;
                }
            }
            return matchedDigits >= MIN_VISIBLE_DIGITS;
        }

        return false;
    }

    public static MatchResult findUniqueMatch(
        List<CandidateAccount> candidates,
        String bankCode,
        String hintRaw
    ) {
        if (candidates == null || candidates.isEmpty() || bankCode == null || bankCode.isBlank()) {
            return MatchResult.unmatched();
        }
        String normalizedHint = normalize(hintRaw);
        if (normalizedHint == null || countDigits(normalizedHint) < MIN_VISIBLE_DIGITS) {
            return MatchResult.unmatched();
        }
        String targetBank = bankCode.trim().toUpperCase();

        UUID matchedId = null;
        int matchCount = 0;
        for (CandidateAccount acc : candidates) {
            if (!acc.isActive()) continue;
            if (acc.bankCode() == null || !targetBank.equals(acc.bankCode().trim().toUpperCase())) continue;
            if (acc.maskedAccountNumber() == null || acc.maskedAccountNumber().isBlank()) continue;
            if (matches(acc.maskedAccountNumber(), normalizedHint)) {
                matchCount++;
                if (matchCount > 1) {
                    return MatchResult.ambiguous();
                }
                matchedId = acc.id();
            }
        }
        return matchCount == 1 ? MatchResult.matched(matchedId) : MatchResult.unmatched();
    }
}

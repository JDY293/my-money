package com.mymoney.bank;

import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * 8개 은행 자동 연동을 위한 Provider Adapter 인터페이스.
 * 실제 금융 API 자격·계약 확정 전까지 운영 구현체는 등록하지 않는다.
 */
public interface BankProviderAdapter {
    record OAuthTokens(String accessToken, String refreshToken, Instant expiresAt, String userSeqNo, String scope) {}
    record ExternalAccount(String externalAccountId, String fintechUseNum, String name, String maskedNumber, String accountType, long balance) {}

    /**
     * Refresh Token이 만료되었거나 금융기관에서 폐기되어 사용자 재인증이 필요한 경우 던지는 예외.
     * 일시적 네트워크 오류와 구분하기 위해 사용한다.
     */
    class RefreshTokenExpiredException extends RuntimeException {
        public RefreshTokenExpiredException(String message) {
            super(message);
        }
    }

    String getProviderCode();
    boolean supports(String bankCode);
    boolean isMock();
    boolean isTestbed();

    List<ExternalTransactionDto> fetchTransactions(UUID userId, String bankCode, LocalDate from, LocalDate to);

    default String getRedirectUri() {
        return "";
    }

    default String buildAuthorizationUrl(UUID userId, String bankCode, String state) {
        throw new UnsupportedOperationException("OAuth 인증 URL 발급이 아직 구성되지 않았습니다.");
    }

    default OAuthTokens exchangeAuthorizationCode(String code) {
        throw new UnsupportedOperationException("OAuth 토큰 교환이 아직 구성되지 않았습니다.");
    }

    default OAuthTokens refreshAccessToken(String refreshToken) {
        throw new UnsupportedOperationException("OAuth 토큰 갱신이 아직 구성되지 않았습니다.");
    }

    default void revokeConnection(String accessToken, String userSeqNo) {
        // Default no-op for providers without remote revoke endpoint
    }

    default List<ExternalAccount> fetchAccounts(String accessToken, String userSeqNo) {
        return List.of();
    }
}

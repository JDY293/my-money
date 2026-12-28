package com.mymoney.bank;

import com.mymoney.bank.BankDtos.ExternalTransactionDto;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * 금융결제원 오픈뱅킹 v2.0 공식 REST API Adapter.
 * - app.bank.kftc.enabled=true 및 공식 Client ID/Secret 환경변수 설정 시에만 활성화된다.
 * - 기본 baseUrl은 테스트베드(https://testapi.openbanking.or.kr)이며 운영 API는 별도 승인 후 설정한다.
 * - 접근 토큰과 Secret은 로그에 출력하지 않는다.
 */
@Component
@ConditionalOnProperty(name = "app.bank.kftc.enabled", havingValue = "true")
public class KftcOpenBankingAdapter implements BankProviderAdapter {
    private static final DateTimeFormatter KFTC_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final RestClient restClient;
    private final String baseUrl;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final boolean productionEnabled;

    public KftcOpenBankingAdapter(
        @Value("${app.bank.kftc.base-url:${KFTC_BASE_URL:https://testapi.openbanking.or.kr}}") String baseUrl,
        @Value("${KFTC_CLIENT_ID:}") String clientId,
        @Value("${KFTC_CLIENT_SECRET:}") String clientSecret,
        @Value("${app.bank.kftc.redirect-uri:${KFTC_REDIRECT_URI:http://localhost:8080/api/banks/oauth/callback}}") String redirectUri,
        @Value("${app.bank.kftc.production-enabled:false}") boolean productionEnabled
    ) {
        this.baseUrl = (baseUrl == null ? "" : baseUrl.trim()).replaceAll("/+$", "");
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
        this.redirectUri = redirectUri == null ? "" : redirectUri.trim();
        this.productionEnabled = productionEnabled;
        if (!this.baseUrl.isEmpty() && !isTestbed() && !this.productionEnabled) {
            throw new IllegalStateException("운영 오픈뱅킹 URL은 app.bank.kftc.production-enabled=true 명시 설정 없이 사용할 수 없습니다.");
        }
        this.restClient = RestClient.builder().baseUrl(this.baseUrl).build();
    }

    public KftcOpenBankingAdapter(
        String baseUrl,
        String clientId,
        String clientSecret,
        String redirectUri
    ) {
        this(baseUrl, clientId, clientSecret, redirectUri, false);
    }

    @Override
    public String getRedirectUri() {
        return redirectUri;
    }

    private void requireOAuthConfig() {
        if (baseUrl.isBlank()) {
            throw new IllegalStateException("KFTC_BASE_URL 환경변수가 설정되지 않았습니다.");
        }
        if (!isTestbed() && !productionEnabled) {
            throw new IllegalStateException("운영 오픈뱅킹 URL은 명시적 활성화 없이 사용할 수 없습니다.");
        }
        if (clientId.isBlank()) {
            throw new IllegalStateException("KFTC_CLIENT_ID 환경변수가 설정되지 않았습니다.");
        }
        if (clientSecret.isBlank()) {
            throw new IllegalStateException("KFTC_CLIENT_SECRET 환경변수가 설정되지 않았습니다.");
        }
        if (redirectUri.isBlank()) {
            throw new IllegalStateException("KFTC_REDIRECT_URI 환경변수가 설정되지 않았습니다.");
        }
    }

    @Override
    public String getProviderCode() {
        return "KFTC_OPEN_BANKING";
    }

    @Override
    public boolean supports(String bankCode) {
        return BankCatalog.ALL.stream().anyMatch(b -> b.code().equals(bankCode));
    }

    @Override
    public boolean isMock() {
        return false;
    }

    @Override
    public boolean isTestbed() {
        return baseUrl.contains("testapi");
    }

    @Override
    public String buildAuthorizationUrl(UUID userId, String bankCode, String state) {
        requireOAuthConfig();
        String encRedirect = URLEncoder.encode(redirectUri, StandardCharsets.UTF_8);
        String encScope = URLEncoder.encode("login inquiry", StandardCharsets.UTF_8);
        return baseUrl + "/oauth/2.0/authorize"
            + "?response_type=code"
            + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
            + "&redirect_uri=" + encRedirect
            + "&scope=" + encScope
            + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8)
            + "&auth_type=0";
    }

    @Override
    @SuppressWarnings("unchecked")
    public OAuthTokens exchangeAuthorizationCode(String code) {
        requireOAuthConfig();
        var form = new LinkedMultiValueMap<String, String>();
        form.add("code", code);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("grant_type", "authorization_code");

        Map<String, Object> res = restClient.post()
            .uri("/oauth/2.0/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(form)
            .retrieve()
            .body(Map.class);
        if (res == null || !res.containsKey("access_token")) {
            throw new IllegalStateException("오픈뱅킹 토큰 발급 응답이 올바르지 않습니다.");
        }
        long expiresIn = ((Number) res.getOrDefault("expires_in", 7776000)).longValue();
        return new OAuthTokens(
            (String) res.get("access_token"),
            (String) res.get("refresh_token"),
            Instant.now().plusSeconds(expiresIn),
            (String) res.get("user_seq_no"),
            (String) res.getOrDefault("scope", "login inquiry")
        );
    }

    @Override
    @SuppressWarnings("unchecked")
    public OAuthTokens refreshAccessToken(String refreshToken) {
        requireOAuthConfig();
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new RefreshTokenExpiredException("저장된 Refresh Token이 없습니다.");
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);
        form.add("scope", "login inquiry");
        form.add("grant_type", "refresh_token");

        Map<String, Object> res = restClient.post()
            .uri("/oauth/2.0/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(form)
            .retrieve()
            .body(Map.class);
        if (res == null || !res.containsKey("access_token")) {
            throw new RefreshTokenExpiredException("오픈뱅킹 토큰 갱신 응답에 access_token이 없습니다.");
        }
        long expiresIn = ((Number) res.getOrDefault("expires_in", 7776000)).longValue();
        Object newRefresh = res.get("refresh_token");
        String refreshOut = (newRefresh instanceof String s && !s.isBlank()) ? s : null;
        return new OAuthTokens(
            (String) res.get("access_token"),
            refreshOut,
            Instant.now().plusSeconds(expiresIn),
            (String) res.get("user_seq_no"),
            res.get("scope") instanceof String sc && !sc.isBlank() ? sc : null
        );
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<ExternalAccount> fetchAccounts(String accessToken, String userSeqNo) {
        Map<String, Object> res = restClient.get()
            .uri(u -> u.path("/v2.0/account/list")
                .queryParam("user_seq_no", userSeqNo)
                .queryParam("include_cancel_yn", "N")
                .queryParam("sort_order", "D")
                .build())
            .header("Authorization", "Bearer " + accessToken)
            .retrieve()
            .body(Map.class);
        if (res == null || !(res.get("res_list") instanceof List<?> rawList)) {
            return List.of();
        }
        List<ExternalAccount> out = new ArrayList<>();
        for (Object item : rawList) {
            if (item instanceof Map<?, ?> m) {
                String finNum = String.valueOf(m.get("fintech_use_num"));
                out.add(new ExternalAccount(
                    finNum,
                    finNum,
                    String.valueOf(m.get("account_alias") != null ? m.get("account_alias") : m.get("product_name")),
                    String.valueOf(m.get("account_num_masked")),
                    "입출금 통장",
                    0L
                ));
            }
        }
        return out;
    }

    @Override
    public List<ExternalTransactionDto> fetchTransactions(UUID userId, String bankCode, LocalDate from, LocalDate to) {
        // Requires persisted user_seq_no + fintech_use_num + decrypted access_token via BankSyncService
        throw new UnsupportedOperationException("계좌별 fintech_use_num과 사용자 인증 토큰으로 조회해야 합니다 (" + from.format(KFTC_DATE) + "~" + to.format(KFTC_DATE) + ").");
    }

    @Override
    public void revokeConnection(String accessToken, String userSeqNo) {
        var body = Map.of("client_use_code", clientId, "user_seq_no", userSeqNo);
        restClient.post()
            .uri("/v2.0/account/cancel")
            .header("Authorization", "Bearer " + accessToken)
            .contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .retrieve()
            .toBodilessEntity();
    }
}

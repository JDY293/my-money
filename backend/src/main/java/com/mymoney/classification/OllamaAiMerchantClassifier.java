package com.mymoney.classification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 로컬 Ollama (기본 qwen2.5:3b) 기반 가맹점 자동 분류 구현체.
 *
 * 보안 및 운영 원칙:
 * - app.classification.provider=ollama 일 때만 활성화된다 (기본값 none).
 * - localhost / 127.0.0.1 loopback 주소만 허용한다 (외부 호스트 fail-closed 차단).
 * - 입력에는 txType, normalizedMerchant, availableCategoryNames 만 포함한다.
 *   (금액, 계좌번호, 사용자 ID, 알림 원문, 금융정보는 전달하지 않는다.)
 * - 요청/응답 원문 및 가맹점명은 로그에 기록하지 않는다.
 * - 미등록 카테고리·불확실한 응답·오류·타임아웃 시 notAnalyzed()를 반환해 기존 fallback으로 넘긴다.
 */
@Component
@ConditionalOnProperty(name = "app.classification.provider", havingValue = "ollama")
public class OllamaAiMerchantClassifier implements AiMerchantClassifier {
    private static final Logger log = LoggerFactory.getLogger(OllamaAiMerchantClassifier.class);
    private static final int MIN_CONFIDENCE = 60;
    private static final int MAX_TITLE_LENGTH = 200;
    static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final int READ_BUFFER_SIZE = 4096;

    private final URI chatEndpoint;
    private final String model;
    private final String keepAlive;
    private final Duration timeout;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OllamaAiMerchantClassifier(
        ObjectMapper objectMapper,
        @Value("${app.classification.ollama.base-url:http://127.0.0.1:11434}") String baseUrl,
        @Value("${app.classification.ollama.model:qwen2.5:3b}") String model,
        @Value("${app.classification.ollama.keep-alive:5m}") String keepAlive,
        @Value("${app.classification.ai-timeout-ms:7000}") long timeoutMs
    ) {
        this.objectMapper = objectMapper;
        this.chatEndpoint = validateLoopbackChatEndpoint(baseUrl);
        this.model = (model == null || model.isBlank()) ? "qwen2.5:3b" : model.trim();
        this.keepAlive = (keepAlive == null || keepAlive.isBlank()) ? "5m" : keepAlive.trim();
        this.timeout = Duration.ofMillis(Math.max(100L, timeoutMs));
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(this.timeout)
            .build();
    }

    static URI validateLoopbackChatEndpoint(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("Ollama base-url must not be blank.");
        }
        URI uri = URI.create(baseUrl.trim().replaceAll("/+$", ""));
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme)) {
            throw new IllegalArgumentException("Ollama base-url must use http loopback.");
        }
        if (!"127.0.0.1".equals(host) && !"localhost".equals(host)) {
            throw new IllegalArgumentException("Ollama base-url must strictly target 127.0.0.1 or localhost.");
        }
        return URI.create(uri.toString() + "/api/chat");
    }

    @Override
    public AiClassificationResult classify(AiClassificationRequest request) {
        if (request == null
            || request.normalizedMerchant() == null
            || request.normalizedMerchant().isBlank()
            || request.availableCategoryNames() == null
            || request.availableCategoryNames().isEmpty()) {
            return AiClassificationResult.notAnalyzed("OLLAMA_SKIP");
        }
        String txType = "INCOME".equals(request.txType()) ? "INCOME" : "EXPENSE";
        List<String> allowed = request.availableCategoryNames().stream()
            .filter(s -> s != null && !s.isBlank())
            .map(String::trim)
            .toList();
        if (allowed.isEmpty()) {
            return AiClassificationResult.notAnalyzed("OLLAMA_SKIP");
        }

        try {
            String requestBody = buildRequestJson(txType, request.normalizedMerchant().trim(), allowed);
            HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(chatEndpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                .build();

            HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    log.warn("Ollama classification returned non-2xx status={}", response.statusCode());
                    return AiClassificationResult.notAnalyzed("OLLAMA_HTTP_" + response.statusCode());
                }
                String body = readBoundedUtf8(in, MAX_RESPONSE_BYTES);
                if (body == null) {
                    log.warn("Ollama classification response exceeded max size limit={} bytes", MAX_RESPONSE_BYTES);
                    return AiClassificationResult.notAnalyzed("OLLAMA_RESPONSE_TOO_LARGE");
                }
                return parseAndValidateResponse(body, allowed);
            }
        } catch (java.net.http.HttpTimeoutException ex) {
            log.warn("Ollama classification timed out after {}ms", timeout.toMillis());
            return AiClassificationResult.notAnalyzed("OLLAMA_TIMEOUT");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Ollama classification interrupted");
            return AiClassificationResult.notAnalyzed("OLLAMA_INTERRUPTED");
        } catch (Exception ex) {
            log.warn("Ollama classification failed error={}", ex.getClass().getSimpleName());
            return AiClassificationResult.notAnalyzed("OLLAMA_ERROR");
        }
    }

    private String buildRequestJson(String txType, String normalizedMerchant, List<String> allowedCategories) throws Exception {
        String systemPrompt = """
            당신은 보수적인 한국 은행 가맹점 업종 분류기입니다.
            반드시 allowed_categories 목록에 있는 카테고리 중 정확히 하나만 선택하세요. 새 카테고리를 만들지 마세요.
            구매한 개별 상품을 추측하지 말고 가맹점 업종 기준으로만 분류하세요.

            업종 경계 기준:
            - 카페·간식: 커피전문점, 베이커리, 디저트, 아이스크림 전문점 (예: "메가커피", "뚜레쥬르")
            - 식비: 식당, 패스트푸드, 치킨, 배달앱, 편의점, 대형마트, 슈퍼마켓 (예: "gs슈퍼", "요기요", "버거킹")
            - 쇼핑: 온라인 종합몰, 의류, 화장품, 잡화 리테일 (예: "지마켓", "자라", "에이블리")
            - 생활용품: 가구, 인테리어, 생활잡화 전문점 (예: "오늘의집", "모던하우스")
            - 교통: 버스, 지하철, 기차, 택시, 호출앱, 주유소, 주차장, 고속도로 통행료 (예: "고속버스", "에쓰오일")
            - 주거·통신: 이동통신사, 인터넷, 전기, 가스, 수도, 관리비, 월세 (예: "알뜰폰", "한국가스공사")
            - 의료·건강: 병원, 의원, 치과, 한의원, 약국, 건강검진 (예: "연세의원", "온누리약국")
            - 문화·여가: 영화관, OTT, 도서, 공연, 여행, 숙박, 헬스장 (예: "메가박스", "인터파크", "왓챠")
            - 기타: 업종을 알 수 없는 상호, 무작위 문자열, 모호한 영문/숫자 코드

            업종이 확실하지 않거나 임의 문자열이면 반드시 category를 "기타"로 하고 confidence를 40 이하로 설정하세요.
            오직 JSON 객체 하나만 출력하세요: {"category":"...","title":"간결한 거래제목","confidence":0-100}
            """.trim();

        Map<String, Object> userPayload = new LinkedHashMap<>();
        userPayload.put("txType", txType);
        userPayload.put("normalizedMerchant", normalizedMerchant);
        userPayload.put("allowed_categories", allowedCategories);

        Map<String, Object> options = new LinkedHashMap<>();
        options.put("temperature", 0);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        body.put("format", "json");
        body.put("keep_alive", keepAlive);
        body.put("options", options);
        body.put("messages", List.of(
            Map.of("role", "system", "content", systemPrompt),
            Map.of("role", "user", "content", objectMapper.writeValueAsString(userPayload))
        ));
        return objectMapper.writeValueAsString(body);
    }

    static String readBoundedUtf8(InputStream in, int maxBytes) throws IOException {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, READ_BUFFER_SIZE));
        byte[] buffer = new byte[READ_BUFFER_SIZE];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                return null;
            }
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private AiClassificationResult parseAndValidateResponse(String responseBody, List<String> allowedCategories) {
        if (responseBody == null || responseBody.isBlank()) {
            return AiClassificationResult.notAnalyzed("OLLAMA_EMPTY");
        }
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode contentNode = root.path("message").path("content");
            if (!contentNode.isTextual() || contentNode.asText().isBlank()) {
                return AiClassificationResult.notAnalyzed("OLLAMA_BAD_JSON");
            }
            JsonNode parsed = objectMapper.readTree(contentNode.asText());
            if (!parsed.isObject()) {
                return AiClassificationResult.notAnalyzed("OLLAMA_BAD_JSON");
            }
            String category = parsed.path("category").isTextual() ? parsed.path("category").asText().trim() : "";
            if (category.isEmpty() || !allowedCategories.contains(category)) {
                log.info("Ollama classification rejected unregistered or empty category");
                return AiClassificationResult.notAnalyzed("OLLAMA_UNREGISTERED_CATEGORY");
            }
            JsonNode confNode = parsed.path("confidence");
            if (!confNode.isNumber()) {
                return AiClassificationResult.notAnalyzed("OLLAMA_LOW_CONFIDENCE");
            }
            int confidence = Math.min(100, Math.max(0, confNode.asInt()));
            if (confidence < MIN_CONFIDENCE) {
                log.info("Ollama classification rejected low confidence");
                return AiClassificationResult.notAnalyzed("OLLAMA_LOW_CONFIDENCE");
            }
            String title = parsed.path("title").isTextual() ? parsed.path("title").asText().trim() : "";
            if (title.length() > MAX_TITLE_LENGTH) {
                title = title.substring(0, MAX_TITLE_LENGTH);
            }
            return new AiClassificationResult(true, category, title.isEmpty() ? null : title, confidence, "OLLAMA:" + model);
        } catch (Exception ex) {
            log.warn("Ollama response JSON parse failed error={}", ex.getClass().getSimpleName());
            return AiClassificationResult.notAnalyzed("OLLAMA_BAD_JSON");
        }
    }
}

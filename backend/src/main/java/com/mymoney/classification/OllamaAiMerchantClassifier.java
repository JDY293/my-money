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
        @Value("${app.classification.ai-timeout-ms:5000}") long timeoutMs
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
            You are a conservative Korean bank merchant classifier.
            Choose EXACTLY ONE category from allowed_categories. Never invent new categories.
            Do not guess specific purchased items. Use a concise merchant-based title only.
            If uncertain, set confidence below 60.
            Respond with JSON only: {"category":"...","title":"...","confidence":0-100}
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

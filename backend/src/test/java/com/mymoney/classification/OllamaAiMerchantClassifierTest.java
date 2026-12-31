package com.mymoney.classification;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OllamaAiMerchantClassifierTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private String startServer(int status, String body, long delayMs, AtomicReference<String> capturedBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            if (capturedBody != null) {
                capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            }
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void classifiesKoreanMerchantAndSendsOnlyAllowedMinimalFields() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        String responseJson = """
            {"message":{"content":"{\\"category\\":\\"카페·간식\\",\\"title\\":\\"스타벅스 결제\\",\\"confidence\\":92}"}}
            """;
        String baseUrl = startServer(200, responseJson, 0, captured);

        var classifier = new OllamaAiMerchantClassifier(MAPPER, baseUrl, "qwen2.5:3b", "5m", 3000);
        var req = new AiMerchantClassifier.AiClassificationRequest(
            "EXPENSE", "스타벅스", List.of("식비", "카페·간식", "쇼핑", "기타")
        );
        var res = classifier.classify(req);

        assertTrue(res.analyzed());
        assertEquals("카페·간식", res.suggestedCategoryName());
        assertEquals("스타벅스 결제", res.suggestedTitle());
        assertEquals(92, res.confidence());
        assertEquals("OLLAMA:qwen2.5:3b", res.provider());

        // Verify request options & minimal payload (no amount, account, userId, raw notification)
        JsonNode reqNode = MAPPER.readTree(captured.get());
        assertEquals("qwen2.5:3b", reqNode.path("model").asText());
        assertEquals(false, reqNode.path("stream").asBoolean());
        assertEquals("json", reqNode.path("format").asText());
        assertEquals("5m", reqNode.path("keep_alive").asText());
        assertEquals(0, reqNode.path("options").path("temperature").asInt());
        String userMsg = reqNode.path("messages").get(1).path("content").asText();
        assertTrue(userMsg.contains("스타벅스"));
        assertFalse(userMsg.contains("amount"));
        assertFalse(userMsg.contains("account"));
        assertFalse(userMsg.contains("userId"));
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        String baseUrl = startServer(200, "{\"message\":{\"content\":\"not-json\"}}", 0, null);
        var classifier = new OllamaAiMerchantClassifier(MAPPER, baseUrl, "qwen2.5:3b", "5m", 3000);
        var res = classifier.classify(new AiMerchantClassifier.AiClassificationRequest(
            "EXPENSE", "올리브영", List.of("쇼핑", "기타")
        ));
        assertFalse(res.analyzed());
        assertEquals("OLLAMA_BAD_JSON", res.provider());
    }

    @Test
    void rejectsUnregisteredCategory() throws Exception {
        String responseJson = """
            {"message":{"content":"{\\"category\\":\\"신규미등록\\",\\"title\\":\\"올리브영 결제\\",\\"confidence\\":95}"}}
            """;
        String baseUrl = startServer(200, responseJson, 0, null);
        var classifier = new OllamaAiMerchantClassifier(MAPPER, baseUrl, "qwen2.5:3b", "5m", 3000);
        var res = classifier.classify(new AiMerchantClassifier.AiClassificationRequest(
            "EXPENSE", "올리브영", List.of("쇼핑", "기타")
        ));
        assertFalse(res.analyzed());
        assertEquals("OLLAMA_UNREGISTERED_CATEGORY", res.provider());
    }

    @Test
    void rejectsLowConfidenceResponse() throws Exception {
        String responseJson = """
            {"message":{"content":"{\\"category\\":\\"쇼핑\\",\\"title\\":\\"알수없는상점 결제\\",\\"confidence\\":40}"}}
            """;
        String baseUrl = startServer(200, responseJson, 0, null);
        var classifier = new OllamaAiMerchantClassifier(MAPPER, baseUrl, "qwen2.5:3b", "5m", 3000);
        var res = classifier.classify(new AiMerchantClassifier.AiClassificationRequest(
            "EXPENSE", "알수없는상점", List.of("쇼핑", "기타")
        ));
        assertFalse(res.analyzed());
        assertEquals("OLLAMA_LOW_CONFIDENCE", res.provider());
    }

    @Test
    void handlesHttp500ConnectionFailureAndTimeoutSafely() throws Exception {
        String baseUrl500 = startServer(500, "{\"error\":\"internal\"}", 0, null);
        var c500 = new OllamaAiMerchantClassifier(MAPPER, baseUrl500, "qwen2.5:3b", "5m", 2000);
        var r500 = c500.classify(new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "쿠팡", List.of("쇼핑")));
        assertFalse(r500.analyzed());
        assertEquals("OLLAMA_HTTP_500", r500.provider());
        server.stop(0);
        int closedPort = server.getAddress().getPort();
        server = null;

        // Connection failure on closed loopback port
        var cConn = new OllamaAiMerchantClassifier(MAPPER, "http://127.0.0.1:" + closedPort, "qwen2.5:3b", "5m", 1000);
        var rConn = cConn.classify(new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "쿠팡", List.of("쇼핑")));
        assertFalse(rConn.analyzed());
        assertEquals("OLLAMA_ERROR", rConn.provider());

        // Timeout
        String baseUrlSlow = startServer(200, "{\"message\":{\"content\":\"{}\"}}", 600, null);
        var cTimeout = new OllamaAiMerchantClassifier(MAPPER, baseUrlSlow, "qwen2.5:3b", "5m", 150);
        var rTimeout = cTimeout.classify(new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "쿠팡", List.of("쇼핑")));
        assertFalse(rTimeout.analyzed());
        assertEquals("OLLAMA_TIMEOUT", rTimeout.provider());
    }

    @Test
    void blocksNonLoopbackUrlsAndPreservesNoOpDefault() {
        assertThrows(IllegalArgumentException.class, () ->
            new OllamaAiMerchantClassifier(MAPPER, "https://api.example.com", "qwen2.5:3b", "5m", 2000)
        );
        assertThrows(IllegalArgumentException.class, () ->
            new OllamaAiMerchantClassifier(MAPPER, "http://10.0.0.5:11434", "qwen2.5:3b", "5m", 2000)
        );
        assertThrows(IllegalArgumentException.class, () ->
            new OllamaAiMerchantClassifier(MAPPER, "https://127.0.0.1:11434", "qwen2.5:3b", "5m", 2000)
        );

        var noop = new NoOpAiMerchantClassifier();
        var res = noop.classify(new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "스타벅스", List.of("카페·간식")));
        assertFalse(res.analyzed());
        assertEquals("NONE", res.provider());
    }

    @Test
    void acceptsExact64KbResponseAndRejectsOversizedIncludingChunkedWithoutContentLength() throws Exception {
        String baseJson = "{\"message\":{\"content\":\"{\\\"category\\\":\\\"쇼핑\\\",\\\"title\\\":\\\"쿠팡 결제\\\",\\\"confidence\\\":90}\"}}";
        int baseLen = baseJson.getBytes(StandardCharsets.UTF_8).length;
        int exactPad = OllamaAiMerchantClassifier.MAX_RESPONSE_BYTES - baseLen;
        assertTrue(exactPad > 0);

        // 1. Exact 64KB boundary (65,536 bytes) -> ACCEPTED
        String exact64Kb = baseJson + " ".repeat(exactPad);
        assertEquals(OllamaAiMerchantClassifier.MAX_RESPONSE_BYTES, exact64Kb.getBytes(StandardCharsets.UTF_8).length);
        String exactUrl = startServer(200, exact64Kb, 0, null);
        var exactClassifier = new OllamaAiMerchantClassifier(MAPPER, exactUrl, "qwen2.5:3b", "5m", 3000);
        var exactRes = exactClassifier.classify(new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "쿠팡", List.of("쇼핑", "기타")));
        assertTrue(exactRes.analyzed());
        assertEquals("쇼핑", exactRes.suggestedCategoryName());
        server.stop(0);
        server = null;

        // 2. 64KB + 1 byte (65,537 bytes) with Content-Length -> REJECTED safely
        String overByOne = exact64Kb + " ";
        assertEquals(OllamaAiMerchantClassifier.MAX_RESPONSE_BYTES + 1, overByOne.getBytes(StandardCharsets.UTF_8).length);
        String overUrl = startServer(200, overByOne, 0, null);
        var overClassifier = new OllamaAiMerchantClassifier(MAPPER, overUrl, "qwen2.5:3b", "5m", 3000);
        var overRes = overClassifier.classify(new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "쿠팡", List.of("쇼핑", "기타")));
        assertFalse(overRes.analyzed());
        assertEquals("OLLAMA_RESPONSE_TOO_LARGE", overRes.provider());
        server.stop(0);
        server = null;

        // 3. Chunked transfer encoding (NO Content-Length header) exceeding 64KB -> REJECTED safely without buffering full body
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            // responseLength = 0 instructs JDK HttpServer to use Transfer-Encoding: chunked (no Content-Length)
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                byte[] chunk = " ".repeat(8192).getBytes(StandardCharsets.UTF_8);
                os.write(baseJson.getBytes(StandardCharsets.UTF_8));
                for (int i = 0; i < 16; i++) {
                    os.write(chunk);
                }
            } catch (IOException ignored) {
                // Client intentionally stops reading & closes stream once 64KB limit is exceeded
            }
        });
        server.start();
        var chunkedClassifier = new OllamaAiMerchantClassifier(MAPPER, "http://127.0.0.1:" + server.getAddress().getPort(), "qwen2.5:3b", "5m", 3000);
        var chunkedRes = chunkedClassifier.classify(new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "쿠팡", List.of("쇼핑", "기타")));
        assertFalse(chunkedRes.analyzed());
        assertEquals("OLLAMA_RESPONSE_TOO_LARGE", chunkedRes.provider());
    }

    @Test
    void handlesSevenSecondTimeoutBoundaryAndConnectionOrJsonFailures() throws Exception {
        String okResponse = """
            {"message":{"content":"{\\"category\\":\\"쇼핑\\",\\"title\\":\\"이케아 결제\\",\\"confidence\\":88}"}}
            """;
        var req = new AiMerchantClassifier.AiClassificationRequest("EXPENSE", "이케아", List.of("쇼핑", "생활용품", "기타"));

        // 1. Default @Value annotations are consistently 7000ms
        var ollamaCtor = OllamaAiMerchantClassifier.class.getDeclaredConstructors()[0];
        String ollamaVal = ollamaCtor.getParameters()[4]
            .getAnnotation(org.springframework.beans.factory.annotation.Value.class).value();
        assertEquals("${app.classification.ai-timeout-ms:7000}", ollamaVal);

        var serviceCtor = MerchantClassificationService.class.getDeclaredConstructors()[0];
        String serviceVal = serviceCtor.getParameters()[5]
            .getAnnotation(org.springframework.beans.factory.annotation.Value.class).value();
        assertEquals("${app.classification.ai-timeout-ms:7000}", serviceVal);

        // 2. Normal response within 2s (0ms mock delay)
        String fastUrl = startServer(200, okResponse, 0, null);
        var classifier = new OllamaAiMerchantClassifier(MAPPER, fastUrl, "qwen2.5:3b", "5m", 7000);
        long t0 = System.currentTimeMillis();
        var fastRes = classifier.classify(req);
        long fastElapsed = System.currentTimeMillis() - t0;
        assertTrue(fastRes.analyzed());
        assertTrue(fastElapsed < 2000, "Fast response took " + fastElapsed + "ms");
        server.stop(0);
        server = null;

        // 3. 5.5s delayed normal response succeeds under 7s timeout
        String delay55Url = startServer(200, okResponse, 5500, null);
        var c55 = new OllamaAiMerchantClassifier(MAPPER, delay55Url, "qwen2.5:3b", "5m", 7000);
        var r55 = c55.classify(req);
        assertTrue(r55.analyzed());
        assertEquals("쇼핑", r55.suggestedCategoryName());
        server.stop(0);
        server = null;

        // 4. 6.9s delayed normal response succeeds under 7s timeout
        String delay69Url = startServer(200, okResponse, 6900, null);
        var c69 = new OllamaAiMerchantClassifier(MAPPER, delay69Url, "qwen2.5:3b", "5m", 7000);
        var r69 = c69.classify(req);
        assertTrue(r69.analyzed());
        assertEquals("쇼핑", r69.suggestedCategoryName());
        server.stop(0);
        server = null;

        // 5. >7s delayed response (7.4s) times out safely with OLLAMA_TIMEOUT
        String delayOverUrl = startServer(200, okResponse, 7400, null);
        var cOver = new OllamaAiMerchantClassifier(MAPPER, delayOverUrl, "qwen2.5:3b", "5m", 7000);
        var rOver = cOver.classify(req);
        assertFalse(rOver.analyzed());
        assertEquals("OLLAMA_TIMEOUT", rOver.provider());
    }
}

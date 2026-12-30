package com.mymoney.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.mymoney.classification.AiMerchantClassifier;
import com.mymoney.classification.NoOpAiMerchantClassifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiProviderArchitectureTest {

    @Test
    void parsesAllowedProvidersAndRejectsUnsupportedOrDisabledGemini() {
        assertEquals(AiProviderId.NONE, AiProviderId.parseAndValidateEnabled(null));
        assertEquals(AiProviderId.NONE, AiProviderId.parseAndValidateEnabled(""));
        assertEquals(AiProviderId.NONE, AiProviderId.parseAndValidateEnabled("none"));
        assertEquals(AiProviderId.OLLAMA, AiProviderId.parseAndValidateEnabled("ollama"));
        assertEquals(AiProviderId.OLLAMA, AiProviderId.parseAndValidateEnabled(" OLLAMA "));

        IllegalStateException geminiEx = assertThrows(
            IllegalStateException.class,
            () -> AiProviderId.parseAndValidateEnabled("gemini")
        );
        assertTrue(geminiEx.getMessage().contains("gemini"));

        IllegalStateException unknownEx = assertThrows(
            IllegalStateException.class,
            () -> AiProviderId.parseAndValidateEnabled("openai")
        );
        assertTrue(unknownEx.getMessage().contains("Unsupported"));
    }

    @Test
    void configValidatesBothGlobalAndClassificationProvidersFailFast() {
        var cfg = new AiProviderConfig();
        var props = cfg.aiProviderProperties("none", "ollama", 5000);
        assertEquals(AiProviderId.NONE, props.globalProvider());
        assertEquals(AiProviderId.OLLAMA, props.classificationProvider());
        assertEquals(5000L, props.timeoutMs());

        assertThrows(IllegalStateException.class, () -> cfg.aiProviderProperties("gemini", "none", 5000));
        assertThrows(IllegalStateException.class, () -> cfg.aiProviderProperties("none", "invalid", 5000));
    }

    @Test
    void featureInterfacesAreIndependentAndNoOpByDefaultWithoutNetworkCalls() {
        AiMerchantClassifier classifier = new NoOpAiMerchantClassifier();
        AiTextGenerator textGenerator = new NoOpAiTextGenerator();
        AiSpendingAnalyzer spendingAnalyzer = new NoOpAiSpendingAnalyzer();

        var clsRes = classifier.classify(new AiMerchantClassifier.AiClassificationRequest(
            "EXPENSE", "스타벅스", List.of("카페·간식", "기타")
        ));
        var txtRes = textGenerator.generate(new AiTextGenerator.TextGenerationRequest("sys", "user"));
        var anaRes = spendingAnalyzer.analyze(new AiSpendingAnalyzer.SpendingAnalysisRequest(
            "2026-12", List.of(new AiSpendingAnalyzer.CategorySummary("식비", 100000, 5))
        ));

        assertFalse(clsRes.analyzed());
        assertEquals("NONE", clsRes.provider());
        assertFalse(txtRes.generated());
        assertEquals("NONE", txtRes.provider());
        assertFalse(anaRes.analyzed());
        assertEquals("NONE", anaRes.provider());
    }
}

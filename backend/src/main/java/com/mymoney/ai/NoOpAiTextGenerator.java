package com.mymoney.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnMissingBean(AiTextGenerator.class)
public class NoOpAiTextGenerator implements AiTextGenerator {
    @Override
    public TextGenerationResult generate(TextGenerationRequest request) {
        return TextGenerationResult.notGenerated("NONE");
    }
}

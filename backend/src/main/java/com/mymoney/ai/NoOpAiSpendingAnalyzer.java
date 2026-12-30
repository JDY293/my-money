package com.mymoney.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnMissingBean(AiSpendingAnalyzer.class)
public class NoOpAiSpendingAnalyzer implements AiSpendingAnalyzer {
    @Override
    public SpendingAnalysisResult analyze(SpendingAnalysisRequest request) {
        return SpendingAnalysisResult.notAnalyzed("NONE");
    }
}

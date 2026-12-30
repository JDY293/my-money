package com.mymoney.ai;

import java.util.List;

/**
 * 소비 패턴 분석 기능 인터페이스 (향후 확장용, 현재 기본 NoOp).
 * - 집계 통계(카테고리명, 합계, 건수)만 다루며 계좌번호·알림 원문·사용자 ID를 포함하지 않는다.
 */
public interface AiSpendingAnalyzer {

    record CategorySummary(String categoryName, long totalAmount, int transactionCount) {}

    record SpendingAnalysisRequest(String periodLabel, List<CategorySummary> summaries) {}

    record SpendingAnalysisResult(boolean analyzed, String summary, String provider) {
        public static SpendingAnalysisResult notAnalyzed(String provider) {
            return new SpendingAnalysisResult(false, null, provider);
        }
    }

    SpendingAnalysisResult analyze(SpendingAnalysisRequest request);
}

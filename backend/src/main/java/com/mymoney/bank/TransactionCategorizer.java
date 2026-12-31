package com.mymoney.bank;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 거래처명 및 적요 기반 자동 가계부 카테고리 추천기.
 * - 확실하지 않은 거래는 낮은 신뢰도(needsReview = true)로 반환해 사용자가 확인하도록 한다.
 * - 사용자가 직접 수정한 거래(category_source = 'USER')는 동기화 시 덮어쓰지 않는다.
 */
@Component
public class TransactionCategorizer {

    public record Classification(String categoryName, int confidence, boolean needsReview) {}

    private record Rule(Pattern pattern, String categoryName, int confidence) {}

    private static final Pattern CORP_WRAPPER = Pattern.compile("(\\(주\\)|주식회사|㈜|\\(유\\)|유한회사)");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private static final List<Rule> STRICT_COUNTERPARTY_EXPENSE_RULES = List.of(
        // SRT / (주)에스알 / 에스알 -> 교통 (타 법인명·개인명 부분 문자열 오분류 방지)
        new Rule(Pattern.compile("^(srt(\\s+.*)?|에스알)$"), "교통", 92),
        // 교보문고 / 교보문고 지점명 -> 문화·여가
        new Rule(Pattern.compile("^교보문고(\\s+[가-힣a-zA-Z0-9]{1,12}점)?$"), "문화·여가", 92),
        // 한샘 / 한샘몰 / 한샘 지점명 -> 생활용품
        new Rule(Pattern.compile("^한샘(몰)?(\\s+[가-힣a-zA-Z0-9]{1,12}점)?$"), "생활용품", 92)
    );

    private static final List<Rule> INCOME_RULES = List.of(
        new Rule(Pattern.compile("급여|월급|상여|성과급"), "월급", 95),
        new Rule(Pattern.compile("이자|배당|캐시백|환급"), "금융수익", 90),
        new Rule(Pattern.compile("용돈|지원금"), "용돈", 80)
    );

    private static final List<Rule> EXPENSE_RULES = List.of(
        new Rule(Pattern.compile("스타벅스|투썸|이디야|메가|컴포즈|빽다방|카페|커피|베이커리|디저트"), "카페·간식", 92),
        new Rule(Pattern.compile("gs25|cu|씨유|세븐일레븐|이마트24|편의점|마트|홈플러스|이마트|롯데마트"), "식비", 88),
        new Rule(Pattern.compile("배달|우아한형제|쿠팡이츠|요기요|식당|김밥|버거|맥도날드|롯데리아|치킨|피자|분식|국밥"), "식비", 88),
        new Rule(Pattern.compile("티머니|코레일|카카오t|택시|버스|지하철|교통|주유|하이패스"), "교통", 90),
        new Rule(Pattern.compile("skt|sk텔레콤|kt|lgu|lg유플러스|통신|월세|관리비|전기요금|도시가스|수도요금"), "주거·통신", 92),
        new Rule(Pattern.compile("쿠팡|네이버페이|무신사|올리브영|다이소|11번가|지마켓|쇼핑"), "쇼핑", 82),
        new Rule(Pattern.compile("병원|약국|의원|치과|한의원|의료"), "의료·건강", 90),
        new Rule(Pattern.compile("넷플릭스|유튜브|스포티파이|cgv|메가박스|롯데시네마|영화|공연"), "문화·여가", 88)
    );

    public Classification classify(String txType, String counterparty, String memo) {
        String normalizedCp = normalizeCounterparty(counterparty);
        String text = ((counterparty == null ? "" : counterparty) + " " + (memo == null ? "" : memo)).toLowerCase(Locale.ROOT).trim();
        if (text.isEmpty()) {
            return new Classification("기타", 20, true);
        }
        if (!"INCOME".equals(txType) && !normalizedCp.isEmpty()) {
            for (Rule rule : STRICT_COUNTERPARTY_EXPENSE_RULES) {
                if (rule.pattern().matcher(normalizedCp).matches()) {
                    return new Classification(rule.categoryName(), rule.confidence(), rule.confidence() < 75);
                }
            }
        }
        List<Rule> rules = "INCOME".equals(txType) ? INCOME_RULES : EXPENSE_RULES;
        for (Rule rule : rules) {
            if (rule.pattern().matcher(text).find()) {
                return new Classification(rule.categoryName(), rule.confidence(), rule.confidence() < 75);
            }
        }
        return new Classification("기타", 35, true);
    }

    private static String normalizeCounterparty(String counterparty) {
        if (counterparty == null || counterparty.isBlank()) {
            return "";
        }
        String cleaned = CORP_WRAPPER.matcher(counterparty).replaceAll(" ");
        return MULTI_SPACE.matcher(cleaned).replaceAll(" ").trim().toLowerCase(Locale.ROOT);
    }
}

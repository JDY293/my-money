package com.mymoney.ledger;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerDtos.StatisticsSummaryDto;
import java.time.YearMonth;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/statistics")
public class StatisticsController {
    private final LedgerService ledger;

    public StatisticsController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping
    public StatisticsSummaryDto get(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam(required = false) String yearMonth
    ) {
        String ym = (yearMonth != null && yearMonth.matches("\\d{4}-\\d{2}")) ? yearMonth : YearMonth.now().toString();
        return ledger.getStatistics(user.id(), ym);
    }
}

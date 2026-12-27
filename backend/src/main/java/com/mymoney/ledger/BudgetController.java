package com.mymoney.ledger;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerDtos.BudgetDto;
import com.mymoney.ledger.LedgerDtos.BudgetUpsertRequest;
import jakarta.validation.Valid;
import java.time.YearMonth;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/budgets")
public class BudgetController {
    private final LedgerService ledger;

    public BudgetController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping
    public BudgetDto get(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam(required = false) String yearMonth
    ) {
        String ym = (yearMonth != null && yearMonth.matches("\\d{4}-\\d{2}")) ? yearMonth : YearMonth.now().toString();
        return ledger.getMonthBudget(user.id(), ym);
    }

    @PutMapping
    public BudgetDto save(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody BudgetUpsertRequest req
    ) {
        return ledger.saveMonthBudget(user.id(), req);
    }
}

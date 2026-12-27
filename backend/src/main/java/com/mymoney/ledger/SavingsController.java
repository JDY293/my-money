package com.mymoney.ledger;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerDtos.SavingsGoalDto;
import com.mymoney.ledger.LedgerDtos.SavingsGoalUpsertRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/savings")
public class SavingsController {
    private final LedgerService ledger;

    public SavingsController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping
    public List<SavingsGoalDto> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ledger.listSavingsGoals(user.id());
    }

    @PostMapping
    public ResponseEntity<SavingsGoalDto> create(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody SavingsGoalUpsertRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ledger.createSavingsGoal(user.id(), req));
    }

    @PutMapping("/{id}")
    public SavingsGoalDto update(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @Valid @RequestBody SavingsGoalUpsertRequest req
    ) {
        return ledger.updateSavingsGoal(user.id(), id, req);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        ledger.deleteSavingsGoal(user.id(), id);
        return ResponseEntity.noContent().build();
    }
}

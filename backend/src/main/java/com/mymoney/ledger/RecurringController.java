package com.mymoney.ledger;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/recurring")
public class RecurringController {
    private final LedgerService ledger;

    public RecurringController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping("/rules")
    public List<RecurringRuleDto> listRules(@AuthenticationPrincipal AuthenticatedUser user) {
        return ledger.listRecurringRules(user.id());
    }

    @PostMapping("/rules")
    public ResponseEntity<RecurringRuleDto> createRule(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody RecurringRuleCreateRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ledger.createRecurringRule(user.id(), req));
    }

    @PatchMapping("/rules/{id}/active")
    public RecurringRuleDto setActive(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @RequestBody Map<String, Boolean> body
    ) {
        return ledger.setRecurringRuleActive(user.id(), id, Boolean.TRUE.equals(body.get("isActive")));
    }

    @DeleteMapping("/rules/{id}")
    public ResponseEntity<Void> deleteRule(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        ledger.deleteRecurringRule(user.id(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/occurrences/due")
    public List<RecurringOccurrenceDto> listDue(@AuthenticationPrincipal AuthenticatedUser user) {
        return ledger.listDueOccurrences(user.id());
    }

    @PostMapping("/occurrences/{id}/confirm")
    public TransactionDto confirm(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return ledger.confirmOccurrence(user.id(), id);
    }

    @PostMapping("/occurrences/{id}/skip")
    public ResponseEntity<Void> skip(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        ledger.skipOccurrence(user.id(), id);
        return ResponseEntity.noContent().build();
    }
}

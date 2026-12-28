package com.mymoney.ledger;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerDtos.AccountActiveRequest;
import com.mymoney.ledger.LedgerDtos.AccountDto;
import com.mymoney.ledger.LedgerDtos.AccountHiddenRequest;
import com.mymoney.ledger.LedgerDtos.AccountUpsertRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {
    private final LedgerService ledger;

    public AccountController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping
    public List<AccountDto> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ledger.listAccounts(user.id());
    }

    @GetMapping("/{id}")
    public AccountDto get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return ledger.getAccount(user.id(), id);
    }

    @PostMapping
    public ResponseEntity<AccountDto> create(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody AccountUpsertRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ledger.createAccount(user.id(), req));
    }

    @PutMapping("/{id}")
    public AccountDto update(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @Valid @RequestBody AccountUpsertRequest req
    ) {
        return ledger.updateAccount(user.id(), id, req);
    }

    @PatchMapping("/{id}/active")
    public AccountDto setActive(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @RequestBody AccountActiveRequest req
    ) {
        return ledger.setAccountActive(user.id(), id, req.isActive());
    }

    @PatchMapping("/{id}/hidden")
    public AccountDto setHidden(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @RequestBody AccountHiddenRequest req
    ) {
        return ledger.setAccountHidden(user.id(), id, req.isHidden());
    }
}

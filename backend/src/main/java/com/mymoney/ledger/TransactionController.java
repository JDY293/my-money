package com.mymoney.ledger;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerDtos.*;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {
    private final LedgerService ledger;

    public TransactionController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping
    public List<TransactionDto> list(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam(required = false) String yearMonth,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(required = false) String txType,
        @RequestParam(required = false) UUID categoryId,
        @RequestParam(required = false) UUID accountId,
        @RequestParam(required = false) String query
    ) {
        return ledger.listTransactions(user.id(), yearMonth, from, to, txType, categoryId, accountId, query);
    }

    @GetMapping("/{id}")
    public TransactionDto get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return ledger.getTransaction(user.id(), id);
    }

    @PostMapping
    public ResponseEntity<TransactionDto> create(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody TransactionCreateRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ledger.createTransaction(user.id(), req));
    }

    @PutMapping("/{id}")
    public TransactionDto update(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @Valid @RequestBody TransactionUpdateRequest req
    ) {
        return ledger.updateTransaction(user.id(), id, req);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        ledger.deleteTransaction(user.id(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/trash")
    public List<TransactionDto> listTrash(@AuthenticationPrincipal AuthenticatedUser user) {
        return ledger.listTrashedTransactions(user.id());
    }

    @PostMapping("/{id}/restore")
    public TransactionDto restore(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return ledger.restoreTransaction(user.id(), id);
    }

    @DeleteMapping("/{id}/permanent")
    public ResponseEntity<Void> permanentDelete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        ledger.permanentlyDeleteTransaction(user.id(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/original-candidates")
    public List<TransactionDto> listOriginalCandidates(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id
    ) {
        return ledger.listOriginalCandidates(user.id(), id);
    }

    @PutMapping("/{id}/original-link")
    public TransactionDto linkOriginal(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @Valid @RequestBody OriginalLinkRequest req
    ) {
        return ledger.linkOriginalTransaction(user.id(), id, req.originalTxId());
    }

    @DeleteMapping("/{id}/original-link")
    public TransactionDto unlinkOriginal(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id
    ) {
        return ledger.unlinkOriginalTransaction(user.id(), id);
    }

    @PutMapping("/{id}/account-link")
    public TransactionDto linkAccount(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @Valid @RequestBody AccountLinkRequest req
    ) {
        return ledger.linkTransactionAccount(user.id(), id, req.accountId());
    }

    @PostMapping("/import/commit")
    public ImportCommitResultDto commitImport(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestBody List<ImportCandidateDto> rows
    ) {
        return ledger.commitImport(user.id(), rows);
    }

    @GetMapping("/export/csv")
    public ResponseEntity<byte[]> exportCsv(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam(required = false) String yearMonth,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(required = false) String txType,
        @RequestParam(required = false) UUID categoryId,
        @RequestParam(required = false) UUID accountId,
        @RequestParam(required = false) String query
    ) {
        String csv = ledger.exportCsv(user.id(), yearMonth, from, to, txType, categoryId, accountId, query);
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"my-money-transactions.csv\"")
            .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
            .body(csv.getBytes(StandardCharsets.UTF_8));
    }
}

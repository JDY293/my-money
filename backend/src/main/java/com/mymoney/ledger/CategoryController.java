package com.mymoney.ledger;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.ledger.LedgerDtos.CategoryCreateRequest;
import com.mymoney.ledger.LedgerDtos.CategoryDto;
import com.mymoney.ledger.LedgerDtos.CategoryUpdateRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/categories")
public class CategoryController {
    private final LedgerService ledger;

    public CategoryController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping
    public List<CategoryDto> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ledger.listCategories(user.id());
    }

    @PostMapping
    public ResponseEntity<CategoryDto> create(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody CategoryCreateRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ledger.createCategory(user.id(), req));
    }

    @PutMapping("/{id}")
    public CategoryDto update(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @Valid @RequestBody CategoryUpdateRequest req
    ) {
        return ledger.updateCategory(user.id(), id, req);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        ledger.deleteCategory(user.id(), id);
        return ResponseEntity.noContent().build();
    }
}

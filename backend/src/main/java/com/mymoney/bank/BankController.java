package com.mymoney.bank;

import com.mymoney.bank.BankDtos.BankCatalogItemDto;
import com.mymoney.bank.BankDtos.BankConnectionDto;
import com.mymoney.bank.BankDtos.SyncLogDto;
import com.mymoney.config.AuthenticatedUser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class BankController {
    private final BankSyncService service;

    public BankController(BankSyncService service) {
        this.service = service;
    }

    @GetMapping("/api/banks")
    public List<BankCatalogItemDto> catalog(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listCatalog(user != null ? user.id() : null);
    }

    @GetMapping("/api/banks/oauth/{bankCode}/authorize")
    public Map<String, String> authorizeUrl(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable String bankCode
    ) {
        return Map.of("authorizeUrl", service.buildOAuthAuthorizeUrl(user.id(), bankCode));
    }

    @GetMapping("/api/banks/oauth/callback")
    public BankSyncService.OAuthCallbackResult oauthCallback(
        @RequestParam(required = false) String code,
        @RequestParam(required = false) String state,
        @RequestParam(required = false) String error,
        @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return service.handleOAuthCallback(code, state, error, user != null ? user.id() : null);
    }

    @GetMapping("/api/bank-connections")
    public List<BankConnectionDto> connections(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listConnections(user.id());
    }

    @PostMapping("/api/bank-connections/mock/{bankCode}")
    public ResponseEntity<BankConnectionDto> connectMock(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable String bankCode
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.connectMock(user.id(), bankCode));
    }

    @PatchMapping("/api/bank-connections/{id}/auto-sync")
    public BankConnectionDto setAutoSync(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id,
        @RequestBody Map<String, Boolean> body
    ) {
        return service.setAutoSync(user.id(), id, Boolean.TRUE.equals(body.get("autoSyncEnabled")));
    }

    @DeleteMapping("/api/bank-connections/{id}")
    public ResponseEntity<Void> disconnect(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID id
    ) {
        service.disconnect(user.id(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/sync/{connectionId}")
    public SyncLogDto runSync(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID connectionId
    ) {
        return service.runManualSync(user.id(), connectionId);
    }

    @GetMapping("/api/sync/logs")
    public List<SyncLogDto> logs(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam(required = false) UUID bankConnectionId,
        @RequestParam(required = false) String status
    ) {
        return service.listLogs(user.id(), bankConnectionId, status);
    }
}

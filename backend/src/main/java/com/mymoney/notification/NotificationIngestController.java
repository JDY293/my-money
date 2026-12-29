package com.mymoney.notification;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.notification.NotificationIngestDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/notification-ingest")
public class NotificationIngestController {
    private final NotificationIngestService service;

    public NotificationIngestController(NotificationIngestService service) {
        this.service = service;
    }

    @GetMapping("/status")
    public IngestStatusDto status(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.getStatus(user.id());
    }

    @GetMapping("/devices")
    public List<DeviceSummaryDto> devices(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listDevices(user.id());
    }

    /** 로그인 사용자가 Android 앱 등록용 일회용 페어링 코드를 발급한다 (10분 만료). */
    @PostMapping("/devices/pairing-code")
    public ResponseEntity<PairingCodeIssueResponse> issuePairingCode(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.issuePairingCode(user.id()));
    }

    /** Android 앱이 페어링 코드를 제시하여 기기 전용 인증 토큰을 발급받는다. */
    @PostMapping("/devices/pair")
    public ResponseEntity<DevicePairResponse> pairDevice(@Valid @RequestBody DevicePairRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.pairDevice(req));
    }

    @PostMapping("/devices/revoke")
    public ResponseEntity<Void> revokeDevice(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody RevokeDeviceRequest req
    ) {
        service.revokeDevice(user.id(), req.deviceId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/account-links")
    public List<BankAccountLinkStatusDto> accountLinks(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listBankAccountLinks(user.id());
    }

    /** @deprecated 계좌 관리 통합 개편으로 신규 UI에서는 /account-links 를 사용합니다. */
    @Deprecated
    @GetMapping("/payment-methods")
    public List<BankPaymentMethodDto> paymentMethods(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listBankPaymentMethods(user.id());
    }

    @PutMapping("/payment-methods/{bankCode}")
    public BankPaymentMethodDto updatePaymentMethod(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable String bankCode,
        @Valid @RequestBody BankPaymentMethodUpdateRequest req
    ) {
        return service.updateBankPaymentMethod(user.id(), bankCode, req.paymentMethod());
    }

    @GetMapping("/custom-payment-methods")
    public List<CustomPaymentMethodDto> customPaymentMethods(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listCustomPaymentMethods(user.id());
    }

    @PostMapping("/custom-payment-methods")
    public ResponseEntity<CustomPaymentMethodDto> createCustomPaymentMethod(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody CustomPaymentMethodSaveRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(service.createCustomPaymentMethod(user.id(), req.name()));
    }

    @PutMapping("/custom-payment-methods/{id}")
    public CustomPaymentMethodDto updateCustomPaymentMethod(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable java.util.UUID id,
        @Valid @RequestBody CustomPaymentMethodSaveRequest req
    ) {
        return service.updateCustomPaymentMethod(user.id(), id, req.name());
    }

    @DeleteMapping("/custom-payment-methods/{id}")
    public ResponseEntity<Void> deleteCustomPaymentMethod(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable java.util.UUID id
    ) {
        service.deleteCustomPaymentMethod(user.id(), id);
        return ResponseEntity.noContent().build();
    }

    /** 기기 전용 X-Device-Token 인증으로 금융 알림 거래 이벤트를 수신한다. */
    @PostMapping("/transactions")
    public ResponseEntity<IngestTransactionResponse> ingest(
        @RequestHeader(value = "X-Device-Token", required = false) String deviceToken,
        @Valid @RequestBody IngestTransactionRequest req
    ) {
        IngestTransactionResponse res = service.ingestTransaction(deviceToken, req);
        return ResponseEntity.status(res.duplicate() ? HttpStatus.OK : HttpStatus.CREATED).body(res);
    }
}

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

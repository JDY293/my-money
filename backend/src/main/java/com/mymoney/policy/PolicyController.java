package com.mymoney.policy;

import com.mymoney.config.AuthenticatedUser;
import com.mymoney.policy.PolicyDtos.ConsentSubmitRequest;
import com.mymoney.policy.PolicyDtos.CurrentPoliciesResponse;
import com.mymoney.policy.PolicyDtos.UserConsentsResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PolicyController {
    private final PolicyService policyService;

    public PolicyController(PolicyService policyService) {
        this.policyService = policyService;
    }

    @GetMapping("/api/policies/current")
    public CurrentPoliciesResponse getCurrentPolicies() {
        return policyService.getCurrentPolicies();
    }

    @GetMapping("/api/users/me/consents")
    public UserConsentsResponse getMyConsents(@AuthenticationPrincipal AuthenticatedUser user) {
        return policyService.getUserConsents(user.id());
    }

    @PostMapping("/api/users/me/consents")
    public UserConsentsResponse submitMyConsents(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody ConsentSubmitRequest req
    ) {
        policyService.recordConsents(user.id(), req.source(), req.consents());
        return policyService.getUserConsents(user.id());
    }
}

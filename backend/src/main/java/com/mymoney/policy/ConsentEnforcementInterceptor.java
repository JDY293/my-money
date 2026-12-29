package com.mymoney.policy;

import com.mymoney.common.ApiException;
import com.mymoney.config.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 신규 필수 약관/처리방침 재동의 미완료 사용자의 일반 금융 API 접근을 제한한다.
 * - 로그인, 정책 조회(/api/policies/current), 내 정보(/api/users/me), 동의 조회/저장(/api/users/me/consents),
 *   로그아웃, 회원 탈퇴는 항상 허용한다.
 */
@Component
public class ConsentEnforcementInterceptor implements HandlerInterceptor {
    private static final List<String> PROTECTED_PREFIXES = List.of(
        "/api/dashboard",
        "/api/transactions",
        "/api/accounts",
        "/api/categories",
        "/api/budgets",
        "/api/statistics",
        "/api/recurring",
        "/api/savings",
        "/api/bank-connections",
        "/api/sync"
    );

    private final PolicyService policyService;

    public ConsentEnforcementInterceptor(PolicyService policyService) {
        this.policyService = policyService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI();
        if (path == null || !isProtectedFinancialPath(path)) {
            return true;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser user)) {
            return true;
        }
        if (!policyService.hasCurrentRequiredConsents(user.id())) {
            throw new ApiException(
                HttpStatus.FORBIDDEN,
                "CONSENT_REQUIRED",
                "신규 서비스 이용약관 및 개인정보 처리방침에 대한 동의가 필요합니다."
            );
        }
        return true;
    }

    private static boolean isProtectedFinancialPath(String path) {
        for (String prefix : PROTECTED_PREFIXES) {
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }
}

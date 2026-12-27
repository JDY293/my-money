package com.mymoney.auth;

import com.mymoney.auth.AuthDtos.DeleteUserRequest;
import com.mymoney.auth.AuthDtos.UpdateUserRequest;
import com.mymoney.auth.AuthDtos.UserProfileResponse;
import com.mymoney.config.AuthenticatedUser;
import com.mymoney.config.CookieService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
public class UserController {
    private final AuthService authService;
    private final CookieService cookieService;

    public UserController(AuthService authService, CookieService cookieService) {
        this.authService = authService;
        this.cookieService = cookieService;
    }

    @GetMapping("/me")
    public UserProfileResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return authService.getUserProfile(user.id());
    }

    @PatchMapping("/me")
    public UserProfileResponse updateMe(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody UpdateUserRequest req
    ) {
        return authService.updateProfile(user.id(), req.displayName());
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteMe(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody DeleteUserRequest req,
        HttpServletResponse response
    ) {
        authService.deleteUser(user.id(), req.password());
        cookieService.clearRefreshCookie(response);
        return ResponseEntity.noContent().build();
    }
}

package com.masterenglish.api.modules.identity.controller;

import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.infrastructure.security.AuthCookieHelper;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.dto.request.ChangePasswordRequest;
import com.masterenglish.api.modules.identity.dto.request.DeactivateAccountRequest;
import com.masterenglish.api.modules.identity.dto.request.RevokeSessionsRequest;
import com.masterenglish.api.modules.identity.dto.request.UpdateLearningGoalRequest;
import com.masterenglish.api.modules.identity.dto.request.UpdateProfileRequest;
import com.masterenglish.api.modules.identity.dto.response.LearningGoalResponse;
import com.masterenglish.api.modules.identity.dto.response.UserProfileResponse;
import com.masterenglish.api.modules.identity.dto.response.UserSessionResponse;
import com.masterenglish.api.modules.identity.service.AuthSessionService;
import com.masterenglish.api.modules.identity.service.UserService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;
    private final AuthCookieHelper authCookieHelper;
    private final AuthSessionService authSessionService;

    public UserController(UserService userService, AuthCookieHelper authCookieHelper) {
        this(userService, authCookieHelper, null);
    }

    @Autowired
    public UserController(
            UserService userService,
            AuthCookieHelper authCookieHelper,
            AuthSessionService authSessionService) {
        this.userService = Objects.requireNonNull(userService, "userService must not be null");
        this.authCookieHelper =
                Objects.requireNonNull(authCookieHelper, "authCookieHelper must not be null");
        this.authSessionService = authSessionService;
    }

    @PutMapping("/me")
    public ResponseEntity<UserProfileResponse> updateMyProfile(
            @CurrentUser UserPrincipal principal,
            @Valid @RequestBody UpdateProfileRequest request) {
        return ResponseEntity.ok(userService.updateProfile(principal.getId(), request));
    }

    @PostMapping("/me/password")
    public ResponseEntity<Void> changeMyPassword(
            @CurrentUser UserPrincipal principal,
            @Valid @RequestBody ChangePasswordRequest request) {
        userService.changePassword(principal.getId(), request);
        // Every session is revoked, so clear the cookies and make the client sign in again.
        return ResponseEntity.noContent()
                .header(
                        HttpHeaders.SET_COOKIE,
                        authCookieHelper.clearAccessTokenCookie().toString())
                .header(
                        HttpHeaders.SET_COOKIE,
                        authCookieHelper.clearRefreshTokenCookie().toString())
                .build();
    }

    @GetMapping("/me")
    public ResponseEntity<UserProfileResponse> getCurrentUser(
            @CurrentUser UserPrincipal principal) {
        return ResponseEntity.ok(userService.findProfileById(principal.getId()));
    }

    @GetMapping("/me/goal")
    public ResponseEntity<LearningGoalResponse> getMyGoal(@CurrentUser UserPrincipal principal) {
        return ResponseEntity.ok(userService.findGoalByUserId(principal.getId()));
    }

    @PutMapping("/me/goal")
    public ResponseEntity<LearningGoalResponse> updateMyGoal(
            @CurrentUser UserPrincipal principal,
            @Valid @RequestBody UpdateLearningGoalRequest request) {
        return ResponseEntity.ok(userService.updateGoal(principal.getId(), request));
    }

    @GetMapping("/me/sessions")
    public ResponseEntity<List<UserSessionResponse>> listMySessions(
            @CurrentUser UserPrincipal principal) {
        if (authSessionService == null) {
            return ResponseEntity.ok(List.of());
        }
        return ResponseEntity.ok(
                authSessionService.listActiveSessions(principal.getId(), principal.getSessionId()));
    }

    @PostMapping("/me/sessions/revoke-all")
    public ResponseEntity<Void> revokeMySessions(
            @CurrentUser UserPrincipal principal,
            @RequestBody(required = false) RevokeSessionsRequest request) {
        boolean includeCurrent = request != null && request.includeCurrent();
        if (authSessionService != null) {
            authSessionService.revokeAllSessionsForLogout(
                    principal.getId(), includeCurrent ? null : principal.getSessionId());
        }
        if (includeCurrent) {
            return ResponseEntity.noContent()
                    .header(
                            HttpHeaders.SET_COOKIE,
                            authCookieHelper.clearAccessTokenCookie().toString())
                    .header(
                            HttpHeaders.SET_COOKIE,
                            authCookieHelper.clearRefreshTokenCookie().toString())
                    .build();
        }
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> deactivateMyAccount(
            @CurrentUser UserPrincipal principal,
            @Valid @RequestBody DeactivateAccountRequest request) {
        userService.deactivateAccount(principal.getId(), request.currentPassword());
        return ResponseEntity.noContent()
                .header(
                        HttpHeaders.SET_COOKIE,
                        authCookieHelper.clearAccessTokenCookie().toString())
                .header(
                        HttpHeaders.SET_COOKIE,
                        authCookieHelper.clearRefreshTokenCookie().toString())
                .build();
    }
}

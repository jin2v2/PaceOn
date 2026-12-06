package com.isixs.paceon.api.auth.controller;

import com.isixs.paceon.api.auth.dto.AuthTokenResponse;
import com.isixs.paceon.api.auth.dto.GoogleLoginRequest;
import com.isixs.paceon.api.auth.dto.LogoutRequest;
import com.isixs.paceon.api.auth.dto.RefreshTokenRequest;
import com.isixs.paceon.api.auth.service.GoogleAuthService;
import com.isixs.paceon.api.auth.service.LogoutAuthService;
import com.isixs.paceon.api.auth.service.RefreshAuthService;
import com.isixs.paceon.api.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final GoogleAuthService googleAuth;
    private final RefreshAuthService refreshAuth;
    private final LogoutAuthService logoutAuth;

    public AuthController(GoogleAuthService googleAuth, RefreshAuthService refreshAuth,
                          LogoutAuthService logoutAuth) {
        this.googleAuth = googleAuth;
        this.refreshAuth = refreshAuth;
        this.logoutAuth = logoutAuth;
    }

    @PostMapping("/google")
    public ResponseEntity<ApiResponse<AuthTokenResponse>> google(@Valid @RequestBody GoogleLoginRequest request) {
        return ResponseEntity.ok(new ApiResponse<>(googleAuth.login(request)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<AuthTokenResponse>> refresh(@Valid @RequestBody RefreshTokenRequest request) {
        return ResponseEntity.ok(new ApiResponse<>(refreshAuth.refresh(request)));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody LogoutRequest request) {
        logoutAuth.logout(request);
        return ResponseEntity.noContent().build();
    }
}

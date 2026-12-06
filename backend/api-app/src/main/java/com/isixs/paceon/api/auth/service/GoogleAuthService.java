package com.isixs.paceon.api.auth.service;

import com.isixs.paceon.api.auth.dto.AuthTokenResponse;
import com.isixs.paceon.api.auth.dto.GoogleLoginRequest;
import com.isixs.paceon.api.auth.google.GoogleTokenVerifier;
import com.isixs.paceon.api.auth.token.JwtTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.domain.user.entity.User;
import java.time.Clock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class GoogleAuthService {
    private final GoogleTokenVerifier googleTokens;
    private final GoogleUserService users;
    private final JwtTokenProvider accessTokens;
    private final RefreshTokenProvider refreshTokens;
    private final RefreshTokenStore refreshStore;
    private final Clock clock;

    public GoogleAuthService(GoogleTokenVerifier googleTokens, GoogleUserService users,
                             JwtTokenProvider accessTokens, RefreshTokenProvider refreshTokens,
                             RefreshTokenStore refreshStore, Clock clock) {
        this.googleTokens = googleTokens;
        this.users = users;
        this.accessTokens = accessTokens;
        this.refreshTokens = refreshTokens;
        this.refreshStore = refreshStore;
        this.clock = clock;
    }

    public AuthTokenResponse login(GoogleLoginRequest request) {
        if (request.platform() != GoogleLoginRequest.Platform.ANDROID) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        String googleSub = googleTokens.verify(request.idToken()).googleSub();
        User user;
        try {
            user = users.findOrCreateByGoogleSub(googleSub);
        } catch (DataIntegrityViolationException conflict) {
            user = users.findByGoogleSub(googleSub).orElseThrow(() -> conflict);
        }
        if (!user.isActive()) {
            throw new ApiException(ErrorCode.USER_INACTIVE);
        }

        JwtTokenProvider.IssuedAccessToken access = accessTokens.issue(user.getId());
        RefreshTokenProvider.IssuedRefreshToken refresh = refreshTokens.issue();
        refreshStore.replaceForDevice(user.getId(), request.deviceId(), refresh.sessionId(),
                new RefreshTokenStore.RefreshSession(
                user.getId(), request.deviceId(), refresh.tokenHash(), refresh.expiresAt()));
        return new AuthTokenResponse(access.value(), refresh.value(), "Bearer",
                access.expiresIn(clock), user.isProfileCompleted());
    }
}

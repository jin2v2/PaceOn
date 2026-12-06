package com.isixs.paceon.api.auth.service;

import com.isixs.paceon.api.auth.dto.LogoutRequest;
import com.isixs.paceon.api.auth.token.RefreshTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import org.springframework.stereotype.Service;

@Service
public class LogoutAuthService {
    private final CurrentUserProvider currentUser;
    private final RefreshTokenProvider refreshTokens;
    private final RefreshTokenStore refreshStore;

    public LogoutAuthService(CurrentUserProvider currentUser, RefreshTokenProvider refreshTokens,
                             RefreshTokenStore refreshStore) {
        this.currentUser = currentUser;
        this.refreshTokens = refreshTokens;
        this.refreshStore = refreshStore;
    }

    public void logout(LogoutRequest request) {
        int userId = currentUser.currentUserId();
        RefreshTokenProvider.ParsedRefreshToken parsed = parse(request.refreshToken());
        RefreshTokenStore.LogoutResult result = refreshStore.logout(
                parsed.sessionId(), parsed.tokenHash(), request.deviceId(), userId);
        if (result == RefreshTokenStore.LogoutResult.INVALID) {
            throw new ApiException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
    }

    private RefreshTokenProvider.ParsedRefreshToken parse(String value) {
        try {
            return refreshTokens.parse(value);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
    }
}

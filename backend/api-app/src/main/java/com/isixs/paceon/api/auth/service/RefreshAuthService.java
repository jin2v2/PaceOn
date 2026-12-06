package com.isixs.paceon.api.auth.service;

import com.isixs.paceon.api.auth.dto.AuthTokenResponse;
import com.isixs.paceon.api.auth.dto.RefreshTokenRequest;
import com.isixs.paceon.api.auth.token.JwtTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.domain.user.entity.User;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import org.springframework.stereotype.Service;

@Service
public class RefreshAuthService {
    private final RefreshTokenProvider refreshTokens;
    private final RefreshTokenStore refreshStore;
    private final GoogleUserService users;
    private final JwtTokenProvider accessTokens;
    private final Clock clock;

    public RefreshAuthService(RefreshTokenProvider refreshTokens, RefreshTokenStore refreshStore,
                               GoogleUserService users, JwtTokenProvider accessTokens, Clock clock) {
        this.refreshTokens = refreshTokens;
        this.refreshStore = refreshStore;
        this.users = users;
        this.accessTokens = accessTokens;
        this.clock = clock;
    }

    public AuthTokenResponse refresh(RefreshTokenRequest request) {
        RefreshTokenProvider.ParsedRefreshToken parsed = parse(request.refreshToken());
        RefreshTokenStore.RefreshSession current = refreshStore.find(parsed.sessionId())
                .orElseThrow(this::invalidToken);
        if (current.userId() <= 0 || !current.deviceId().equals(request.deviceId())
                || !sameHash(current.tokenHash(), parsed.tokenHash())
                || !current.expiresAt().isAfter(clock.instant())) {
            throw invalidToken();
        }

        User user = users.findById(current.userId()).orElseThrow(this::invalidToken);
        if (!user.isActive()) {
            throw new ApiException(ErrorCode.USER_INACTIVE);
        }

        JwtTokenProvider.IssuedAccessToken access = accessTokens.issue(user.getId());
        RefreshTokenProvider.IssuedRefreshToken replacement = refreshTokens.issue();
        RefreshTokenStore.RefreshSession next = new RefreshTokenStore.RefreshSession(
                user.getId(), request.deviceId(), replacement.tokenHash(), replacement.expiresAt());
        if (!refreshStore.rotate(parsed.sessionId(), parsed.tokenHash(), request.deviceId(), user.getId(),
                replacement.sessionId(), next)) {
            throw invalidToken();
        }
        return new AuthTokenResponse(access.value(), replacement.value(), "Bearer",
                access.expiresIn(clock), user.isProfileCompleted());
    }

    private RefreshTokenProvider.ParsedRefreshToken parse(String value) {
        try {
            return refreshTokens.parse(value);
        } catch (IllegalArgumentException exception) {
            throw invalidToken();
        }
    }

    private boolean sameHash(String stored, String provided) {
        return MessageDigest.isEqual(stored.getBytes(StandardCharsets.US_ASCII),
                provided.getBytes(StandardCharsets.US_ASCII));
    }

    private ApiException invalidToken() {
        return new ApiException(ErrorCode.INVALID_REFRESH_TOKEN);
    }
}

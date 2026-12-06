package com.isixs.paceon.api.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.isixs.paceon.api.auth.dto.LogoutRequest;
import com.isixs.paceon.api.auth.token.RefreshTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LogoutAuthServiceTest {
    private static final String TOKEN = "session.secret";
    private static final String SESSION_ID = "session-id";
    private static final String TOKEN_HASH = "a".repeat(64);

    @Mock CurrentUserProvider currentUser;
    @Mock RefreshTokenProvider refreshTokens;
    @Mock RefreshTokenStore refreshStore;
    private LogoutAuthService service;

    @BeforeEach
    void setUp() {
        service = new LogoutAuthService(currentUser, refreshTokens, refreshStore);
    }

    @Test
    void deletesCurrentSessionSuccessfully() {
        when(currentUser.currentUserId()).thenReturn(7);
        when(refreshTokens.parse(TOKEN))
                .thenReturn(new RefreshTokenProvider.ParsedRefreshToken(SESSION_ID, TOKEN_HASH));
        when(refreshStore.logout(SESSION_ID, TOKEN_HASH, "device", 7))
                .thenReturn(RefreshTokenStore.LogoutResult.DELETED);

        service.logout(new LogoutRequest(TOKEN, "device"));

        verify(refreshStore).logout(SESSION_ID, TOKEN_HASH, "device", 7);
    }

    @Test
    void treatsAbsentSessionAsIdempotentSuccess() {
        when(currentUser.currentUserId()).thenReturn(7);
        when(refreshTokens.parse(TOKEN))
                .thenReturn(new RefreshTokenProvider.ParsedRefreshToken(SESSION_ID, TOKEN_HASH));
        when(refreshStore.logout(SESSION_ID, TOKEN_HASH, "device", 7))
                .thenReturn(RefreshTokenStore.LogoutResult.ABSENT);

        service.logout(new LogoutRequest(TOKEN, "device"));
    }

    @Test
    void rejectsSessionMismatch() {
        when(currentUser.currentUserId()).thenReturn(7);
        when(refreshTokens.parse(TOKEN))
                .thenReturn(new RefreshTokenProvider.ParsedRefreshToken(SESSION_ID, TOKEN_HASH));
        when(refreshStore.logout(SESSION_ID, TOKEN_HASH, "device", 7))
                .thenReturn(RefreshTokenStore.LogoutResult.INVALID);

        assertThatThrownBy(() -> service.logout(new LogoutRequest(TOKEN, "device")))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));
    }

    @Test
    void rejectsMalformedRefreshToken() {
        when(currentUser.currentUserId()).thenReturn(7);
        when(refreshTokens.parse(TOKEN)).thenThrow(new IllegalArgumentException("invalid"));

        assertThatThrownBy(() -> service.logout(new LogoutRequest(TOKEN, "device")))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));
    }

    @Test
    void propagatesStorageFailure() {
        when(currentUser.currentUserId()).thenReturn(7);
        when(refreshTokens.parse(TOKEN))
                .thenReturn(new RefreshTokenProvider.ParsedRefreshToken(SESSION_ID, TOKEN_HASH));
        when(refreshStore.logout(eq(SESSION_ID), eq(TOKEN_HASH), eq("device"), eq(7)))
                .thenThrow(new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE));

        assertThatThrownBy(() -> service.logout(new LogoutRequest(TOKEN, "device")))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.AUTH_STORAGE_UNAVAILABLE));
    }
}

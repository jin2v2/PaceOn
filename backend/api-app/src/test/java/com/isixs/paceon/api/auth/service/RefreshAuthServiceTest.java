package com.isixs.paceon.api.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.isixs.paceon.api.auth.dto.RefreshTokenRequest;
import com.isixs.paceon.api.auth.token.JwtTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.domain.user.entity.User;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(MockitoExtension.class)
class RefreshAuthServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-17T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String RAW = "old-session.old-secret";
    private static final String OLD_HASH = "b".repeat(64);
    private static final String NEW_HASH = "a".repeat(64);

    @Mock RefreshTokenProvider refreshTokens;
    @Mock RefreshTokenStore refreshStore;
    @Mock GoogleUserService users;
    @Mock JwtTokenProvider accessTokens;
    private RefreshAuthService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new RefreshAuthService(refreshTokens, refreshStore, users, accessTokens, CLOCK);
        user = User.createGoogleUser("google-sub", NOW);
        setId(user, 7);
    }

    @Test
    void rotatesUsingInternalUserIdAndRequestDevice() {
        var parsed = new RefreshTokenProvider.ParsedRefreshToken("old-session", OLD_HASH);
        var current = new RefreshTokenStore.RefreshSession(7, "device", OLD_HASH, NOW.plusSeconds(60));
        var access = new JwtTokenProvider.IssuedAccessToken("access", NOW.plusSeconds(1800));
        var replacement = new RefreshTokenProvider.IssuedRefreshToken(
                "new-session", "new-session.new-secret", NEW_HASH, NOW.plusSeconds(120));
        when(refreshTokens.parse(RAW)).thenReturn(parsed);
        when(refreshStore.find("old-session")).thenReturn(Optional.of(current));
        when(users.findById(7)).thenReturn(Optional.of(user));
        when(accessTokens.issue(7)).thenReturn(access);
        when(refreshTokens.issue()).thenReturn(replacement);
        when(refreshStore.rotate(eq("old-session"), eq(OLD_HASH), eq("device"), eq(7),
                eq("new-session"), any())).thenReturn(true);

        var response = service.refresh(new RefreshTokenRequest(RAW, "device"));

        assertThat(response.accessToken()).isEqualTo("access");
        assertThat(response.refreshToken()).isEqualTo("new-session.new-secret");
        verify(accessTokens).issue(7);
        var next = org.mockito.ArgumentCaptor.forClass(RefreshTokenStore.RefreshSession.class);
        verify(refreshStore).rotate(eq("old-session"), eq(OLD_HASH), eq("device"), eq(7), eq("new-session"), next.capture());
        assertThat(next.getValue().userId()).isEqualTo(7);
        assertThat(next.getValue().deviceId()).isEqualTo("device");
        assertThat(next.getValue().tokenHash()).isEqualTo(NEW_HASH);
        assertThat(next.getValue().tokenHash()).isNotEqualTo(replacement.value());
    }

    @Test
    void rejectsMalformedOrMissingOrMismatchedTokens() {
        when(refreshTokens.parse(RAW)).thenThrow(new IllegalArgumentException("invalid"));
        assertInvalid(new RefreshTokenRequest(RAW, "device"));

        var parsed = new RefreshTokenProvider.ParsedRefreshToken("old-session", OLD_HASH);
        doReturn(parsed).when(refreshTokens).parse(RAW);
        doReturn(Optional.empty()).when(refreshStore).find("old-session");
        assertInvalid(new RefreshTokenRequest(RAW, "device"));

        doReturn(Optional.of(new RefreshTokenStore.RefreshSession(7, "other-device", OLD_HASH, NOW.plusSeconds(60))))
                .when(refreshStore).find("old-session");
        assertInvalid(new RefreshTokenRequest(RAW, "device"));
        verifyNoInteractions(users, accessTokens);
    }

    @Test
    void rejectsHashMismatchAndExpiredSession() {
        var parsed = new RefreshTokenProvider.ParsedRefreshToken("old-session", OLD_HASH);
        doReturn(parsed).when(refreshTokens).parse(RAW);
        doReturn(Optional.of(new RefreshTokenStore.RefreshSession(7, "device", "c".repeat(64), NOW.plusSeconds(60))))
                .when(refreshStore).find("old-session");
        assertInvalid(new RefreshTokenRequest(RAW, "device"));

        doReturn(Optional.of(new RefreshTokenStore.RefreshSession(7, "device", OLD_HASH, NOW.minusSeconds(1))))
                .when(refreshStore).find("old-session");
        assertInvalid(new RefreshTokenRequest(RAW, "device"));
        verifyNoInteractions(users, accessTokens);
    }

    @Test
    void rejectsInactiveUser() {
        var parsed = new RefreshTokenProvider.ParsedRefreshToken("old-session", OLD_HASH);
        when(refreshTokens.parse(RAW)).thenReturn(parsed);
        when(refreshStore.find("old-session"))
                .thenReturn(Optional.of(new RefreshTokenStore.RefreshSession(7, "device", OLD_HASH, NOW.plusSeconds(60))));
        setActive(user, false);
        when(users.findById(7)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.refresh(new RefreshTokenRequest(RAW, "device")))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.USER_INACTIVE));
        verifyNoInteractions(accessTokens);
    }

    @Test
    void rejectsWhenAtomicRotationLosesRace() {
        var parsed = new RefreshTokenProvider.ParsedRefreshToken("old-session", OLD_HASH);
        when(refreshTokens.parse(RAW)).thenReturn(parsed);
        when(refreshStore.find("old-session"))
                .thenReturn(Optional.of(new RefreshTokenStore.RefreshSession(7, "device", OLD_HASH, NOW.plusSeconds(60))));
        when(users.findById(7)).thenReturn(Optional.of(user));
        when(accessTokens.issue(7)).thenReturn(new JwtTokenProvider.IssuedAccessToken("access", NOW.plusSeconds(1800)));
        when(refreshTokens.issue()).thenReturn(new RefreshTokenProvider.IssuedRefreshToken(
                "new-session", "new-session.new-secret", NEW_HASH, NOW.plusSeconds(120)));
        when(refreshStore.rotate(any(), any(), any(), anyInt(), any(), any())).thenReturn(false);

        assertInvalid(new RefreshTokenRequest(RAW, "device"));
    }

    @Test
    void propagatesRedisStorageFailure() {
        when(refreshTokens.parse(RAW)).thenReturn(
                new RefreshTokenProvider.ParsedRefreshToken("old-session", OLD_HASH));
        when(refreshStore.find("old-session"))
                .thenThrow(new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE));

        assertThatThrownBy(() -> service.refresh(new RefreshTokenRequest(RAW, "device")))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.AUTH_STORAGE_UNAVAILABLE));
    }

    private void assertInvalid(RefreshTokenRequest request) {
        assertThatThrownBy(() -> service.refresh(request))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));
    }

    private static void setId(User user, int id) {
        try {
            var field = User.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(user, id);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void setActive(User user, boolean active) {
        try {
            var field = User.class.getDeclaredField("active");
            field.setAccessible(true);
            field.set(user, active);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }
}

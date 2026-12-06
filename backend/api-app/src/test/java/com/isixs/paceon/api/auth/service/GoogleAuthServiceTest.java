package com.isixs.paceon.api.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.isixs.paceon.api.AuthTestSupport;
import com.isixs.paceon.api.auth.dto.GoogleLoginRequest;
import com.isixs.paceon.api.auth.google.GoogleTokenVerifier;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@ExtendWith(MockitoExtension.class)
class GoogleAuthServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-17T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock GoogleTokenVerifier googleTokens;
    @Mock GoogleUserService users;
    @Mock RefreshTokenStore refreshStore;
    private GoogleAuthService service;
    private User user;

    @BeforeEach
    void setUp() {
        JwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(new byte[32]));
        JwtTokenProvider access = new JwtTokenProvider(encoder, AuthTestSupport.properties(), CLOCK);
        RefreshTokenProvider refresh = new RefreshTokenProvider(AuthTestSupport.properties(), CLOCK);
        service = new GoogleAuthService(googleTokens, users, access, refresh, refreshStore, CLOCK);
        user = User.createGoogleUser("google-sub", NOW);
        setId(user, 7);
    }

    @Test
    void createsNewUserAndReturnsProfileState() {
        when(googleTokens.verify("id-token")).thenReturn(new GoogleTokenVerifier.VerifiedGoogleUser("google-sub"));
        when(users.findOrCreateByGoogleSub("google-sub")).thenReturn(user);

        var response = service.login(new GoogleLoginRequest("id-token", "device", GoogleLoginRequest.Platform.ANDROID));

        assertThat(response.profileCompleted()).isFalse();
        assertThat(response.expiresIn()).isEqualTo(1800);
        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        verify(refreshStore).replaceForDevice(anyInt(), eq("device"), anyString(), any());
    }

    @Test
    void issuesAndStoresTokensForInternalUserId() {
        JwtTokenProvider accessTokens = mock(JwtTokenProvider.class);
        RefreshTokenProvider refreshTokens = mock(RefreshTokenProvider.class);
        JwtTokenProvider.IssuedAccessToken access =
                new JwtTokenProvider.IssuedAccessToken("access-token", NOW.plusSeconds(1800));
        RefreshTokenProvider.IssuedRefreshToken refresh =
                new RefreshTokenProvider.IssuedRefreshToken(
                        "session-id", "session-id.raw-refresh-secret", "a".repeat(64), NOW.plusSeconds(1200));
        when(googleTokens.verify("id-token"))
                .thenReturn(new GoogleTokenVerifier.VerifiedGoogleUser("google-sub"));
        when(users.findOrCreateByGoogleSub("google-sub")).thenReturn(user);
        when(accessTokens.issue(7)).thenReturn(access);
        when(refreshTokens.issue()).thenReturn(refresh);

        GoogleAuthService testService =
                new GoogleAuthService(googleTokens, users, accessTokens, refreshTokens, refreshStore, CLOCK);
        var response = testService.login(
                new GoogleLoginRequest("id-token", "device-from-request", GoogleLoginRequest.Platform.ANDROID));

        assertThat(response.accessToken()).isEqualTo("access-token");
        assertThat(response.refreshToken()).isEqualTo("session-id.raw-refresh-secret");
        verify(accessTokens).issue(7);
        verify(refreshTokens).issue();
        var session = org.mockito.ArgumentCaptor.forClass(RefreshTokenStore.RefreshSession.class);
        verify(refreshStore).replaceForDevice(eq(7), eq("device-from-request"), eq("session-id"), session.capture());
        assertThat(session.getValue().userId()).isEqualTo(7);
        assertThat(session.getValue().deviceId()).isEqualTo("device-from-request");
        assertThat(session.getValue().tokenHash()).isEqualTo("a".repeat(64));
        assertThat(session.getValue().tokenHash()).isNotEqualTo(refresh.value());
    }

    @Test
    void rejectsInactiveUser() {
        when(googleTokens.verify("id-token")).thenReturn(new GoogleTokenVerifier.VerifiedGoogleUser("google-sub"));
        setActive(user, false);
        when(users.findOrCreateByGoogleSub("google-sub")).thenReturn(user);

        assertThatThrownBy(() -> service.login(new GoogleLoginRequest("id-token", "device", GoogleLoginRequest.Platform.ANDROID)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.USER_INACTIVE));
        verifyNoInteractions(refreshStore);
    }

    @Test
    void retriesLookupAfterUniqueConflictInSeparateServiceCall() {
        when(googleTokens.verify("id-token")).thenReturn(new GoogleTokenVerifier.VerifiedGoogleUser("google-sub"));
        when(users.findOrCreateByGoogleSub("google-sub")).thenThrow(new DataIntegrityViolationException("duplicate"));
        when(users.findByGoogleSub("google-sub")).thenReturn(Optional.of(user));

        assertThat(service.login(new GoogleLoginRequest("id-token", "device", GoogleLoginRequest.Platform.ANDROID)))
                .isNotNull();
        verify(users).findByGoogleSub("google-sub");
    }

    @Test
    void doesNotReturnSuccessWhenRedisSaveFails() {
        when(googleTokens.verify("id-token")).thenReturn(new GoogleTokenVerifier.VerifiedGoogleUser("google-sub"));
        when(users.findOrCreateByGoogleSub("google-sub")).thenReturn(user);
        doThrow(new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE)).when(refreshStore)
                .replaceForDevice(anyInt(), anyString(), anyString(), any());

        assertThatThrownBy(() -> service.login(new GoogleLoginRequest("id-token", "device", GoogleLoginRequest.Platform.ANDROID)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.AUTH_STORAGE_UNAVAILABLE));
    }

    @Test
    void rejectsNonAndroidPlatform() {
        assertThatThrownBy(() -> service.login(new GoogleLoginRequest("id-token", "device", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
        verifyNoInteractions(googleTokens);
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

package com.isixs.paceon.api.common.security;

import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class ActiveUserFilterTest {
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final UserRepository users = mock(UserRepository.class);
    private final SecurityErrorHandler errors = mock(SecurityErrorHandler.class);
    private final ActiveUserFilter filter = new ActiveUserFilter(currentUser, users, errors);
    private final FilterChainProbe chain = new FilterChainProbe();

    @BeforeEach
    void setUp() {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject("7")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        when(currentUser.currentUserId()).thenReturn(7);
    }

    @AfterEach
    void tearDown() { SecurityContextHolder.clearContext(); }

    @Test
    void activeUserContinuesToController() throws Exception {
        User user = User.createGoogleUser("active", Instant.now());
        when(users.findById(7)).thenReturn(Optional.of(user));

        filter.doFilter(new MockHttpServletRequest("GET", "/api/test"),
                new MockHttpServletResponse(), chain);

        assertThat(chain.called).isTrue();
        verifyNoInteractions(errors);
    }

    @Test
    void inactiveUserIsRejectedWithUserInactive() throws Exception {
        User user = User.createGoogleUser("inactive", Instant.now());
        user.deactivate();
        when(users.findById(7)).thenReturn(Optional.of(user));
        var request = new MockHttpServletRequest("GET", "/api/test");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.called).isFalse();
        verify(errors).write(request, response, ErrorCode.USER_INACTIVE);
    }

    @Test
    void withdrawalSkipsActiveCheckButStillReachesController() throws Exception {
        User user = User.createGoogleUser("inactive-withdrawal", Instant.now());
        user.deactivate();
        when(users.findById(7)).thenReturn(Optional.of(user));
        var request = new MockHttpServletRequest("DELETE", "/api/users/me");

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.called).isTrue();
        verifyNoInteractions(users, errors);
    }

    @Test
    void getMeDoesNotSkipActiveCheck() throws Exception {
        User user = User.createGoogleUser("inactive-get-me", Instant.now());
        user.deactivate();
        when(users.findById(7)).thenReturn(Optional.of(user));
        var request = new MockHttpServletRequest("GET", "/api/users/me");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.called).isFalse();
        verify(errors).write(request, response, ErrorCode.USER_INACTIVE);
    }

    @Test
    void nestedWithdrawalPathDoesNotSkipActiveCheck() throws Exception {
        User user = User.createGoogleUser("inactive-profile", Instant.now());
        user.deactivate();
        when(users.findById(7)).thenReturn(Optional.of(user));
        var request = new MockHttpServletRequest("DELETE", "/api/users/me/profile");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(chain.called).isFalse();
        verify(errors).write(request, response, ErrorCode.USER_INACTIVE);
    }

    @Test
    void withdrawalMatchesWhenContextPathIsPresent() throws Exception {
        var request = new MockHttpServletRequest("DELETE", "/paceon/api/users/me");
        request.setContextPath("/paceon");

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.called).isTrue();
        verifyNoInteractions(users, errors);
    }

    private static final class FilterChainProbe implements jakarta.servlet.FilterChain {
        boolean called;
        @Override public void doFilter(jakarta.servlet.ServletRequest request,
                                       jakarta.servlet.ServletResponse response) { called = true; }
    }
}

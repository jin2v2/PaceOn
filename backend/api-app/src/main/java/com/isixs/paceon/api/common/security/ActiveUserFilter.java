package com.isixs.paceon.api.common.security;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class ActiveUserFilter extends OncePerRequestFilter {
    private final CurrentUserProvider currentUser;
    private final UserRepository users;
    private final SecurityErrorHandler errors;
    private final RequestMatcher withdrawalMatcher = PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.DELETE, "/api/users/me");

    public ActiveUserFilter(CurrentUserProvider currentUser, UserRepository users, SecurityErrorHandler errors) {
        this.currentUser = currentUser;
        this.users = users;
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (isWithdrawal(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken)) {
            filterChain.doFilter(request, response);
            return;
        }
        int userId = currentUser.currentUserId();
        Optional<User> user;
        try {
            user = users.findById(userId);
        } catch (DataAccessException exception) {
            errors.write(request, response, ErrorCode.AUTH_STORAGE_UNAVAILABLE);
            return;
        }
        if (user.isEmpty()) {
            errors.write(request, response, ErrorCode.UNAUTHORIZED);
            return;
        }
        if (!user.get().isActive()) {
            errors.write(request, response, ErrorCode.USER_INACTIVE);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean isWithdrawal(HttpServletRequest request) {
        return withdrawalMatcher.matches(request);
    }
}

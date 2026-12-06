package com.isixs.paceon.api.common.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.stereotype.Component;

@Component
public class AuthEndpointBearerTokenResolver implements BearerTokenResolver {
    private final BearerTokenResolver delegate = new DefaultBearerTokenResolver();

    @Override
    public String resolve(HttpServletRequest request) {
        String contextPath = request.getContextPath();
        String path = request.getRequestURI().substring(contextPath.length());
        if ("POST".equalsIgnoreCase(request.getMethod())
                && ("/api/auth/google".equals(path) || "/api/auth/refresh".equals(path))) {
            return null;
        }
        return delegate.resolve(request);
    }
}

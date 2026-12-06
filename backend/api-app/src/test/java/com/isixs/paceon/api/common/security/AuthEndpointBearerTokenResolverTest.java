package com.isixs.paceon.api.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class AuthEndpointBearerTokenResolverTest {
    private final AuthEndpointBearerTokenResolver resolver = new AuthEndpointBearerTokenResolver();

    @Test
    void ignoresBearerTokenOnGoogleLoginPost() {
        assertThat(resolve("POST", "/api/auth/google")).isNull();
    }

    @Test
    void ignoresBearerTokenOnRefreshPost() {
        assertThat(resolve("POST", "/api/auth/refresh")).isNull();
    }

    @Test
    void delegatesRefreshGetToDefaultResolver() {
        assertThat(resolve("GET", "/api/auth/refresh")).isEqualTo("access-token");
    }

    @Test
    void delegatesOtherPostToDefaultResolver() {
        assertThat(resolve("POST", "/api/auth/logout")).isEqualTo("access-token");
    }

    private String resolve(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod(method);
        request.setRequestURI(uri);
        request.addHeader("Authorization", "Bearer access-token");
        return resolver.resolve(request);
    }
}

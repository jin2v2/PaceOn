package com.isixs.paceon.api;

import com.isixs.paceon.api.auth.config.AuthProperties;
import java.time.*;
import java.util.Base64;

public final class AuthTestSupport {
    private AuthTestSupport() {}
    public static final Instant NOW = Instant.parse("2026-09-16T00:00:00Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    // Test-only key, never an application default.
    public static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    public static AuthProperties properties() {
        return new AuthProperties(new AuthProperties.Jwt(KEY, Duration.ofMinutes(30)),
                new AuthProperties.Refresh(Duration.ofDays(14), "paceon:test:auth"));
    }
}

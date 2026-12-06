package com.isixs.paceon.api.auth.config;

import java.time.Duration;
import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties("paceon.auth")
public record AuthProperties(Google google, Jwt jwt, Refresh refresh) {
    public AuthProperties(Jwt jwt, Refresh refresh) {
        this(new Google(null), jwt, refresh);
    }

    @ConstructorBinding
    public AuthProperties {
        if (jwt == null || refresh == null) {
            throw new IllegalArgumentException("JWT and refresh settings are required");
        }
        if (google == null) google = new Google(null);
    }

    public record Google(String clientId) {}

    public record Jwt(String secretBase64, Duration accessTtl) {
        public Jwt {
            required(secretBase64, "JWT key");
            byte[] key;
            try { key = Base64.getDecoder().decode(secretBase64); }
            catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("JWT key must be valid Base64");
            }
            if (key.length < 32) { throw new IllegalArgumentException("JWT key must contain at least 32 bytes"); }
            positiveSeconds(accessTtl);
        }
        @Override public String toString() { return "Jwt[credentials redacted]"; }
    }

    public record Refresh(Duration ttl, String keyPrefix) {
        public Refresh {
            positiveSeconds(ttl);
            required(keyPrefix, "Redis key prefix");
            if (!keyPrefix.matches("[A-Za-z0-9:_-]+")) {
                throw new IllegalArgumentException("Invalid Redis key prefix");
            }
        }
    }

    private static void required(String value, String name) {
        if (value == null || value.isBlank()) { throw new IllegalArgumentException(name + " is required"); }
    }

    private static void positiveSeconds(Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || ttl.getNano() != 0) {
            throw new IllegalArgumentException("Token TTL must be positive whole seconds");
        }
        try { ttl.toMillis(); }
        catch (ArithmeticException exception) { throw new IllegalArgumentException("Token TTL is too large"); }
    }
}

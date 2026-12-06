package com.isixs.paceon.api.auth.token;

import com.isixs.paceon.api.auth.config.AuthProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenProvider {
    private static final int SECRET_BYTES = 32;
    private final SecureRandom random = new SecureRandom();
    private final AuthProperties properties;
    private final Clock clock;

    public RefreshTokenProvider(AuthProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public IssuedRefreshToken issue() {
        String sessionId = UUID.randomUUID().toString();
        byte[] secret = new byte[SECRET_BYTES];
        random.nextBytes(secret);
        String value = sessionId + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        return new IssuedRefreshToken(sessionId, value, hash(value), clock.instant().plus(properties.refresh().ttl()));
    }

    public String hash(String token) {
        if (token == null || token.isBlank()) { throw new IllegalArgumentException("Token required"); }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }

    public ParsedRefreshToken parse(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Invalid refresh token");
        }
        int separator = token.indexOf('.');
        if (separator <= 0 || separator != token.lastIndexOf('.') || separator == token.length() - 1) {
            throw new IllegalArgumentException("Invalid refresh token");
        }
        String sessionId = token.substring(0, separator);
        String secret = token.substring(separator + 1);
        try {
            if (!UUID.fromString(sessionId).toString().equals(sessionId)) {
                throw new IllegalArgumentException("Invalid refresh token");
            }
            byte[] decoded = Base64.getUrlDecoder().decode(secret);
            String canonical = Base64.getUrlEncoder().withoutPadding().encodeToString(decoded);
            if (decoded.length != SECRET_BYTES || !canonical.equals(secret)) {
                throw new IllegalArgumentException("Invalid refresh token");
            }
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid refresh token");
        }
        return new ParsedRefreshToken(sessionId, hash(token));
    }

    public record IssuedRefreshToken(String sessionId, String value, String tokenHash, Instant expiresAt) {
        @Override public String toString() { return "IssuedRefreshToken[credentials redacted]"; }
    }

    public record ParsedRefreshToken(String sessionId, String tokenHash) {
        @Override public String toString() { return "ParsedRefreshToken[credentials redacted]"; }
    }
}

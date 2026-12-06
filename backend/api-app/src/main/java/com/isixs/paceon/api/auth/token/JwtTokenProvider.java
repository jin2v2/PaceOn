package com.isixs.paceon.api.auth.token;

import com.isixs.paceon.api.auth.config.AuthProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;

@Component
public class JwtTokenProvider {
    private final JwtEncoder encoder;
    private final AuthProperties properties;
    private final Clock clock;

    public JwtTokenProvider(JwtEncoder encoder, AuthProperties properties, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
    }

    public IssuedAccessToken issue(int userId) {
        if (userId <= 0) { throw new IllegalArgumentException("Positive internal user ID required"); }
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = now.plus(properties.jwt().accessTtl());
        var claims = JwtClaimsSet.builder().subject(Integer.toString(userId))
                .issuedAt(now).expiresAt(expiresAt).id(UUID.randomUUID().toString())
                .claim("token_type", "access").build();
        String value = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new IssuedAccessToken(value, expiresAt);
    }

    public record IssuedAccessToken(String value, Instant expiresAt) {
        public long expiresIn(Clock clock) {
            return Math.max(0, java.time.Duration.between(clock.instant(), expiresAt).getSeconds());
        }
        @Override public String toString() { return "IssuedAccessToken[value redacted]"; }
    }
}

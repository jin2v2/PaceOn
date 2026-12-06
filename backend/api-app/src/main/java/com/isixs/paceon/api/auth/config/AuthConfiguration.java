package com.isixs.paceon.api.auth.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.time.Clock;
import java.util.Base64;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
public class AuthConfiguration {
    @Bean
    Clock authClock() { return Clock.systemUTC(); }

    @Bean
    JwtEncoder jwtEncoder(AuthProperties properties) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key(properties)));
    }

    @Bean
    JwtDecoder jwtDecoder(AuthProperties properties, Clock clock) {
        var decoder = NimbusJwtDecoder.withSecretKey(key(properties)).macAlgorithm(MacAlgorithm.HS256).build();
        var claimConverter = org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter
                .withDefaults(java.util.Map.of());
        decoder.setClaimSetConverter(claims -> {
            if (!(claims.get("sub") instanceof String)) {
                throw new org.springframework.security.oauth2.jwt.BadJwtException("Invalid subject type");
            }
            return claimConverter.convert(claims);
        });
        decoder.setJwtValidator(jwt -> {
            try {
                var now = clock.instant();
                String subject = jwt.getSubject();
                // Nimbus may coerce a numeric JSON sub to String; enforce the wire type after signature verification.
                Object wireSubject = com.nimbusds.jose.util.JSONObjectUtils.parse(
                        com.nimbusds.jwt.JWTParser.parse(jwt.getTokenValue()).getParsedParts()[1].decodeToString()).get("sub");
                boolean valid = wireSubject instanceof String
                        && jwt.getExpiresAt() != null && jwt.getIssuedAt() != null
                        && jwt.getExpiresAt().isAfter(now)
                        && !jwt.getIssuedAt().isAfter(now)
                        && jwt.getExpiresAt().isAfter(jwt.getIssuedAt())
                        && (jwt.getNotBefore() == null || !jwt.getNotBefore().isAfter(now))
                        && subject != null && subject.matches("[1-9][0-9]{0,9}")
                        && Integer.parseInt(subject) > 0
                        && "access".equals(jwt.getClaimAsString("token_type"));
                if (valid) { return OAuth2TokenValidatorResult.success(); }
            } catch (RuntimeException | java.text.ParseException ignored) {
                // Invalid claim types and out-of-range subjects are authentication failures.
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid access token", null));
        });
        return decoder;
    }

    private SecretKeySpec key(AuthProperties properties) {
        return new SecretKeySpec(Base64.getDecoder().decode(properties.jwt().secretBase64()), "HmacSHA256");
    }
}

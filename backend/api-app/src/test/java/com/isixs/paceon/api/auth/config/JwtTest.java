package com.isixs.paceon.api.auth.config;

import static com.isixs.paceon.api.AuthTestSupport.*;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import com.isixs.paceon.api.auth.token.JwtTokenProvider;

class JwtTest {
    private final AuthConfiguration configuration = new AuthConfiguration();
    private final JwtEncoder encoder = configuration.jwtEncoder(properties());
    private final JwtDecoder decoder = configuration.jwtDecoder(properties(), CLOCK);

    @Test void issuesInternalSubjectAndConfiguredExpiry() {
        var token = new JwtTokenProvider(encoder, properties(), CLOCK).issue(42);
        Jwt jwt = decoder.decode(token.value());
        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getClaimAsString("token_type")).isEqualTo("access");
        assertThat(jwt.getClaims()).doesNotContainKeys("iss", "aud");
        assertThat(token.expiresIn(CLOCK)).isEqualTo(1800);
        assertThat(token.expiresIn(Clock.offset(CLOCK, Duration.ofSeconds(17)))).isEqualTo(1783);
        assertThatThrownBy(() -> new JwtTokenProvider(encoder, properties(), CLOCK).issue(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(token.toString()).doesNotContain(token.value());
    }

    @Test void rejectsTamperingAndExpiry() {
        String value = new JwtTokenProvider(encoder, properties(), CLOCK).issue(42).value();
        String[] parts = value.split("\\.");
        String signature = (parts[2].charAt(0) == 'A' ? "B" : "A") + parts[2].substring(1);
        assertThatThrownBy(() -> decoder.decode(parts[0] + "." + parts[1] + "." + signature))
                .isInstanceOf(JwtException.class);
        var later = configuration.jwtDecoder(properties(), Clock.offset(CLOCK, Duration.ofMinutes(30)));
        assertThatThrownBy(() -> later.decode(value)).isInstanceOf(JwtException.class);
    }

    @Test void rejectsWrongAndMissingClaims() {
        Map<String, Object> changes = Map.of("sub", "2147483648", "token_type", "refresh",
                "iat", NOW.plusSeconds(1), "exp", NOW.minusSeconds(1));
        changes.forEach((name, value) -> {
            Map<String, Object> claims = validClaims();
            claims.put(name, value);
            if (name.equals("exp")) { claims.put("iat", NOW.minusSeconds(60)); }
            assertThatThrownBy(() -> decoder.decode(sign(claims))).as(name).isInstanceOf(JwtException.class);
        });
        for (String subject : List.of("0", "-1", "01", "1.0", "+1", "google-sub", "")) {
            Map<String, Object> claims = validClaims();
            claims.put("sub", subject);
            assertThatThrownBy(() -> decoder.decode(sign(claims))).as(subject).isInstanceOf(JwtException.class);
        }
        for (String name : List.of("exp", "iat", "sub", "token_type")) {
            Map<String, Object> claims = validClaims();
            claims.remove(name);
            assertThatThrownBy(() -> decoder.decode(sign(claims))).as(name).isInstanceOf(JwtException.class);
        }
    }

    @Test void rejectsNumericSubjectAndFutureNotBefore() throws Exception {
        String payload = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of(
                "sub", 42,
                "iat", NOW.getEpochSecond(), "exp", NOW.plusSeconds(1800).getEpochSecond(), "token_type", "access"));
        var signed = new com.nimbusds.jose.JWSObject(
                new com.nimbusds.jose.JWSHeader(com.nimbusds.jose.JWSAlgorithm.HS256),
                new com.nimbusds.jose.Payload(payload));
        signed.sign(new com.nimbusds.jose.crypto.MACSigner(Base64.getDecoder().decode(KEY)));
        assertThatThrownBy(() -> decoder.decode(signed.serialize())).isInstanceOf(JwtException.class);
        var future = validClaims();
        future.put("nbf", NOW.plusSeconds(30));
        assertThatThrownBy(() -> decoder.decode(sign(future))).isInstanceOf(JwtException.class);
    }

    private Map<String, Object> validClaims() {
        return new HashMap<>(Map.of("sub", "42",
                "iat", NOW, "exp", NOW.plusSeconds(1800), "token_type", "access"));
    }
    private String sign(Map<String, Object> claims) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().claims(values -> values.putAll(claims)).build())).getTokenValue();
    }
}

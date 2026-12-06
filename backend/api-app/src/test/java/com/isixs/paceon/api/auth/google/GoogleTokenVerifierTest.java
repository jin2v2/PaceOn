package com.isixs.paceon.api.auth.google;

import static com.isixs.paceon.api.AuthTestSupport.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.json.webtoken.JsonWebSignature;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import java.io.IOException;
import java.security.GeneralSecurityException;
import org.junit.jupiter.api.Test;

class GoogleTokenVerifierTest {
    @Test
    void nullVerifierResultIsInvalidToken() {
        assertInvalid(new GoogleTokenVerifier(idToken -> null));
    }

    @Test
    void unconfiguredVerifierIsServerError() {
        assertThatThrownBy(() -> new GoogleTokenVerifier(properties()).verify("token"))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void missingPayloadIsInvalidToken() {
        GoogleIdToken token = mock(GoogleIdToken.class);
        when(token.getPayload()).thenReturn(null);

        assertInvalid(new GoogleTokenVerifier(idToken -> token));
    }

    @Test
    void missingSubjectIsInvalidToken() {
        assertInvalid(new GoogleTokenVerifier(idToken -> token(new GoogleIdToken.Payload())));
    }

    @Test
    void securityExceptionIsInvalidToken() {
        assertInvalid(new GoogleTokenVerifier(idToken -> {
            throw new GeneralSecurityException("invalid");
        }));
    }

    @Test
    void ioExceptionIsInvalidToken() {
        assertInvalid(new GoogleTokenVerifier(idToken -> {
            throw new IOException("unavailable");
        }));
    }

    @Test
    void malformedTokenIllegalArgumentExceptionIsInvalidToken() {
        assertInvalid(new GoogleTokenVerifier(idToken -> {
            throw new IllegalArgumentException("malformed token");
        }));
    }

    @Test
    void validTokenReturnsGoogleSubject() {
        GoogleIdToken.Payload payload = new GoogleIdToken.Payload().setSubject("google-sub");

        assertThat(new GoogleTokenVerifier(idToken -> token(payload)).verify("token").googleSub())
                .isEqualTo("google-sub");
    }

    private static void assertInvalid(GoogleTokenVerifier verifier) {
        assertThatThrownBy(() -> verifier.verify("token"))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.code()).isEqualTo(ErrorCode.INVALID_GOOGLE_ID_TOKEN));
    }

    private static GoogleIdToken token(GoogleIdToken.Payload payload) {
        return new GoogleIdToken(new JsonWebSignature.Header(), payload, new byte[0], new byte[0]);
    }
}

package com.isixs.paceon.api.auth.google;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.json.jackson2.JacksonFactory;
import com.isixs.paceon.api.auth.config.AuthProperties;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Collections;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class GoogleTokenVerifier {
    private static final Logger log = LoggerFactory.getLogger(GoogleTokenVerifier.class);
    private final TokenVerifier verifier;

    @Autowired
    public GoogleTokenVerifier(AuthProperties properties) {
        this(createTokenVerifier(properties));
    }

    GoogleTokenVerifier(TokenVerifier verifier) {
        this.verifier = verifier;
    }

    private static GoogleIdTokenVerifier createVerifier(AuthProperties properties) {
        try {
            String clientId = properties.google().clientId();
            if (clientId == null || clientId.isBlank()) {
                return null;
            } else {
                return new GoogleIdTokenVerifier.Builder(
                        GoogleNetHttpTransport.newTrustedTransport(), JacksonFactory.getDefaultInstance())
                        .setAudience(Collections.singletonList(clientId))
                        .build();
            }
        } catch (GeneralSecurityException | IOException exception) {
            throw new IllegalStateException("Google token verifier initialization failed", exception);
        }
    }

    private static TokenVerifier createTokenVerifier(AuthProperties properties) {
        GoogleIdTokenVerifier verifier = createVerifier(properties);
        return verifier == null ? null : verifier::verify;
    }

    public VerifiedGoogleUser verify(String idToken) {
        if (verifier == null) {
            log.error("Google OAuth client ID is not configured");
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        if (idToken == null || idToken.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_GOOGLE_ID_TOKEN);
        }
        try {
            GoogleIdToken token = verifier.verify(idToken);
            if (token == null || token.getPayload() == null || token.getPayload().getSubject() == null
                    || token.getPayload().getSubject().isBlank()) {
                throw new ApiException(ErrorCode.INVALID_GOOGLE_ID_TOKEN);
            }
            return new VerifiedGoogleUser(token.getPayload().getSubject());
        } catch (GeneralSecurityException | IOException exception) {
            throw new ApiException(ErrorCode.INVALID_GOOGLE_ID_TOKEN);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.INVALID_GOOGLE_ID_TOKEN);
        }
    }

    public record VerifiedGoogleUser(String googleSub) {}

    @FunctionalInterface
    interface TokenVerifier {
        GoogleIdToken verify(String idToken) throws GeneralSecurityException, IOException;
    }
}

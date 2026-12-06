package com.isixs.paceon.api.auth.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AuthDtoSecurityTest {
    @Test
    void requestAndResponseToStringRedactCredentials() {
        String idToken = "google-id-token-secret";
        String accessToken = "access-token-secret";
        String refreshToken = "refresh-token-secret";

        assertThat(new GoogleLoginRequest(idToken, "device", GoogleLoginRequest.Platform.ANDROID).toString())
                .doesNotContain(idToken);
        assertThat(new AuthTokenResponse(accessToken, refreshToken, "Bearer", 1800, false).toString())
                .doesNotContain(accessToken)
                .doesNotContain(refreshToken);
        assertThat(new LogoutRequest(refreshToken, "device").toString())
                .doesNotContain(refreshToken);
    }
}

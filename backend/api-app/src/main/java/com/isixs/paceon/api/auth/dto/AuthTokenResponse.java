package com.isixs.paceon.api.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AuthTokenResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("token_type") String tokenType,
        @JsonProperty("expires_in") long expiresIn,
        @JsonProperty("profile_completed") boolean profileCompleted
) {
    @Override
    public String toString() {
        return "AuthTokenResponse[credentials redacted, token_type=" + tokenType
                + ", expires_in=" + expiresIn + ", profile_completed=" + profileCompleted + "]";
    }
}

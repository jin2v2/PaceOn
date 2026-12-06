package com.isixs.paceon.api.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LogoutRequest(
        @NotBlank @JsonProperty("refresh_token") String refreshToken,
        @NotBlank @Size(max = 100) @JsonProperty("device_id") String deviceId
) {
    @Override
    public String toString() {
        return "LogoutRequest[refresh_token redacted, device_id redacted]";
    }
}

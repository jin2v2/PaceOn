package com.isixs.paceon.api.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record GoogleLoginRequest(
        @NotBlank @JsonProperty("id_token") String idToken,
        @NotBlank @Size(max = 100) @JsonProperty("device_id") String deviceId,
        @NotNull @JsonProperty("platform") Platform platform
) {
    public enum Platform { ANDROID }

    @Override
    public String toString() {
        return "GoogleLoginRequest[id_token redacted, device_id redacted, platform=" + platform + "]";
    }
}

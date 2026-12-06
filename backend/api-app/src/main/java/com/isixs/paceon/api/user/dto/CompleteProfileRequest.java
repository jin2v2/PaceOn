package com.isixs.paceon.api.user.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CompleteProfileRequest(
        @NotBlank
        @Size(min = 1, max = 8)
        @Pattern(regexp = "^[가-힣A-Za-z0-9]+$")
        String nickname,

        @NotNull
        @JsonProperty("birth_year")
        Short birthYear,

        @NotNull
        @DecimalMin(value = "50.0")
        @DecimalMax(value = "250.0")
        @JsonProperty("height_cm")
        BigDecimal heightCm,

        @NotNull
        @DecimalMin(value = "10.0")
        @DecimalMax(value = "300.0")
        @JsonProperty("weight_kg")
        BigDecimal weightKg,

        @NotNull
        @JsonProperty("heart_rate_consent")
        Boolean heartRateConsent
) {
}

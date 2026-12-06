package com.isixs.paceon.api.user.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.user.entity.User;
import java.math.BigDecimal;
import java.time.Instant;

public record UserProfileResponse(
        String nickname,
        @JsonProperty("birth_year") Short birthYear,
        @JsonProperty("height_cm") BigDecimal heightCm,
        @JsonProperty("weight_kg") BigDecimal weightKg,
        @JsonProperty("profile_completed") boolean profileCompleted,
        @JsonProperty("heart_rate_consent") boolean heartRateConsent,
        @JsonProperty("consent_updated_at") Instant consentUpdatedAt,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt
) {
    public static UserProfileResponse from(User user) {
        return new UserProfileResponse(
                user.getNickname(), user.getBirthYear(), user.getHeightCm(), user.getWeightKg(),
                user.isProfileCompleted(), user.isConsentGranted(), user.getConsentUpdatedAt(),
                user.getCreatedAt(), user.getUpdatedAt());
    }
}

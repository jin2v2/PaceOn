package com.isixs.paceon.api.prescription.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.prescription.type.Zone;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record PrescriptionModelRequest(
        @JsonProperty("request_id") UUID requestId,
        @JsonProperty("user_id") Integer userId,
        @JsonProperty("requested_zone") Zone requestedZone,
        @JsonProperty("available_min") Integer availableMin,
        Profile profile,
        @JsonProperty("runner_state") Map<String, Object> runnerState
) {
    public PrescriptionModelRequest {
        Objects.requireNonNull(requestId);
        Objects.requireNonNull(userId);
        Objects.requireNonNull(requestedZone);
        Objects.requireNonNull(availableMin);
        Objects.requireNonNull(profile);
        runnerState = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(runnerState)));
    }

    public record Profile(
            @JsonProperty("birth_year") Short birthYear,
            @JsonProperty("height_cm") BigDecimal heightCm,
            @JsonProperty("weight_kg") BigDecimal weightKg,
            @JsonProperty("heart_rate_consent") boolean heartRateConsent
    ) {
        public Profile {
            Objects.requireNonNull(birthYear);
            Objects.requireNonNull(heightCm);
            Objects.requireNonNull(weightKg);
        }
    }
}

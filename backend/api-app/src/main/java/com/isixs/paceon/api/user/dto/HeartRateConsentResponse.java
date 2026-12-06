package com.isixs.paceon.api.user.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

public record HeartRateConsentResponse(
        boolean granted,
        @JsonProperty("updated_at") Instant updatedAt
) {
}

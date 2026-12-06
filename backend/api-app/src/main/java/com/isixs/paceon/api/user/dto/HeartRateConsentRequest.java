package com.isixs.paceon.api.user.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

public record HeartRateConsentRequest(
        @JsonProperty("granted") JsonNode granted
) {
}

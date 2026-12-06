package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.running.type.PhoneEventType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record PhoneEventRequest(
        @NotNull
        @PositiveOrZero
        @JsonProperty("occurred_at_ms")
        Long occurredAtMs,

        @NotNull
        @JsonProperty("event_type")
        PhoneEventType eventType,

        @PositiveOrZero
        @JsonProperty("segment_no")
        Short segmentNo
) {
}

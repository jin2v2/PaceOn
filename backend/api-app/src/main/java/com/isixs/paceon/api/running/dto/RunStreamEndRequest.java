package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.util.UUID;

public record RunStreamEndRequest(
        @NotBlank
        String type,

        @NotNull
        @JsonProperty("schemaVersion")
        Integer schemaVersion,

        @NotNull
        @JsonProperty("clientRunId")
        UUID clientRunId,

        @NotNull
        @Min(1)
        @JsonProperty("totalSampleCount")
        Integer totalSampleCount,

        @NotNull
        @PositiveOrZero
        @JsonProperty("lastSequence")
        Long lastSequence
) {
}

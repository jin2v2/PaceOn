package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.running.type.RunType;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record RunCreateRequest(
        @NotNull
        @JsonProperty("run_id")
        UUID runId,

        @NotNull
        @JsonProperty("run_type")
        RunType runType,

        @JsonProperty("prescription_id")
        Long prescriptionId
) {
}

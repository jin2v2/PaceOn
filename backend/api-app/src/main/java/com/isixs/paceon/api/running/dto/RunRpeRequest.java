package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record RunRpeRequest(
        @NotNull
        @Min(0)
        @Max(10)
        @JsonProperty("rpe_cr10")
        Short rpeCr10
) {
}

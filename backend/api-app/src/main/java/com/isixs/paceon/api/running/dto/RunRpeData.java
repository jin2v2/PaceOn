package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

public record RunRpeData(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("rpe_cr10")
        short rpeCr10,

        boolean reprocessing
) {
}

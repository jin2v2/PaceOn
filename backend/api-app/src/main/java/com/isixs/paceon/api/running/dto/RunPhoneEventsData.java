package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

public record RunPhoneEventsData(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("accepted_count")
        int acceptedCount
) {
}

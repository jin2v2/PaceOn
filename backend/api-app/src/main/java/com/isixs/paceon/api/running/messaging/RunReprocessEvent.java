package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

public record RunReprocessEvent(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("run_session_id")
        Long runSessionId,

        @JsonProperty("user_id")
        Integer userId,

        String reason,

        @JsonProperty("requested_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant requestedAt
) {
    private static final String RPE_ARRIVED = "RPE_ARRIVED";

    public static RunReprocessEvent rpeArrived(
            UUID runId,
            Long runSessionId,
            Integer userId,
            Instant requestedAt
    ) {
        return new RunReprocessEvent(
                runId,
                runSessionId,
                userId,
                RPE_ARRIVED,
                requestedAt
        );
    }
}

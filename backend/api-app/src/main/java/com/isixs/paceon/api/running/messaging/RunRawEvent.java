package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record RunRawEvent(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("run_session_id")
        Long runSessionId,

        @JsonProperty("user_id")
        Integer userId,

        @JsonProperty("batch_id")
        UUID batchId,

        @JsonProperty("sequence_start")
        Long sequenceStart,

        @JsonProperty("sequence_end")
        Long sequenceEnd,

        @JsonProperty("sample_count")
        Integer sampleCount,

        @JsonProperty("raw_batch")
        JsonNode rawBatch,

        @JsonProperty("received_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant receivedAt
) {
}

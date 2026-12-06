package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RunEndedEvent(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("run_session_id")
        Long runSessionId,

        @JsonProperty("user_id")
        Integer userId,

        @JsonProperty("ended_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant endedAt,

        @JsonProperty("last_sequence")
        long lastSequence,

        @JsonProperty("total_sample_count")
        int totalSampleCount,

        String reason
) {
    private static final String STREAM_COMPLETE = "STREAM_COMPLETE";

    public RunEndedEvent {
        Objects.requireNonNull(runId);
        Objects.requireNonNull(runSessionId);
        Objects.requireNonNull(userId);
        Objects.requireNonNull(endedAt);
        Objects.requireNonNull(reason);
        if (lastSequence < 0 || totalSampleCount < 1
                || lastSequence - totalSampleCount + 1 < 0) {
            throw new IllegalArgumentException("종료 이벤트의 샘플 범위가 올바르지 않습니다.");
        }
    }

    public static RunEndedEvent streamComplete(
            UUID runId,
            Long runSessionId,
            Integer userId,
            Instant endedAt,
            long lastSequence,
            int totalSampleCount
    ) {
        return new RunEndedEvent(
                runId,
                runSessionId,
                userId,
                endedAt,
                lastSequence,
                totalSampleCount,
                STREAM_COMPLETE
        );
    }
}

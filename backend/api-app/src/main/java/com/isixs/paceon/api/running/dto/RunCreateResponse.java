package com.isixs.paceon.api.running.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;

import java.time.Instant;
import java.util.UUID;

public record RunCreateResponse(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("run_type")
        RunType runType,

        @JsonProperty("status")
        RunStatus status,

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @JsonProperty("created_at")
        Instant createdAt
) {
    public static RunCreateResponse from(RunSession runSession) {
        return new RunCreateResponse(
                runSession.getRunUuid(),
                runSession.getRunType(),
                runSession.getStatus(),
                runSession.getCreatedAt()
        );
    }
}

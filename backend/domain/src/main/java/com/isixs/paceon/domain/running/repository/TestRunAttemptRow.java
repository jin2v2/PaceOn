package com.isixs.paceon.domain.running.repository;

import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record TestRunAttemptRow(
        Long runSessionId,
        UUID runId,
        RunType runType,
        RunStatus status,
        Instant createdAt,
        Instant endedAt,
        Long resultRunSessionId
) {
    public TestRunAttemptRow(Long runSessionId, UUID runId, RunType runType, RunStatus status, Instant createdAt) {
        this(runSessionId, runId, runType, status, createdAt, null, null);
    }

    public TestRunAttemptRow {
        Objects.requireNonNull(runSessionId);
        Objects.requireNonNull(runId);
        Objects.requireNonNull(runType);
        Objects.requireNonNull(status);
        Objects.requireNonNull(createdAt);
    }
}

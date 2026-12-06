package com.isixs.paceon.api.runnerstate.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import com.isixs.paceon.domain.running.type.RunType;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record RunnerStateData(
        RunnerStateStatus status,
        Map<String, Object> state,
        @JsonProperty("next_action") RunType nextAction,
        @JsonProperty("updated_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant updatedAt
) {
    public RunnerStateData {
        Objects.requireNonNull(status);
        if (state != null) {
            state = Collections.unmodifiableMap(new LinkedHashMap<>(state));
        }
    }

    public static RunnerStateData notReady() {
        return new RunnerStateData(
                RunnerStateStatus.NOT_READY,
                null,
                null,
                null
        );
    }

    public static RunnerStateData ready(RunnerStateCurrent current) {
        Objects.requireNonNull(current);
        return new RunnerStateData(
                RunnerStateStatus.READY,
                current.getStateJson(),
                null,
                current.getUpdatedAt()
        );
    }
}

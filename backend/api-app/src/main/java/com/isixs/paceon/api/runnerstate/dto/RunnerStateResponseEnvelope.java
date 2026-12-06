package com.isixs.paceon.api.runnerstate.dto;

import java.util.Objects;

public record RunnerStateResponseEnvelope(RunnerStateData data) {
    public RunnerStateResponseEnvelope {
        Objects.requireNonNull(data);
    }
}

package com.isixs.paceon.api.testrun.dto;

import java.util.Objects;

public record TestRunStatusResponseEnvelope(TestRunStatusData data) {
    public TestRunStatusResponseEnvelope {
        Objects.requireNonNull(data);
    }
}

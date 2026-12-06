package com.isixs.paceon.api.testrun.dto;

import java.util.Objects;

public record TestStepsData(
        TestStepStatusData r1,
        TestStepStatusData r2,
        TestStepStatusData r3
) {
    public TestStepsData {
        Objects.requireNonNull(r1);
        Objects.requireNonNull(r2);
        Objects.requireNonNull(r3);
    }
}

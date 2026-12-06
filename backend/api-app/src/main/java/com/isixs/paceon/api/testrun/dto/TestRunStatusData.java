package com.isixs.paceon.api.testrun.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.domain.running.type.RunType;

import java.time.LocalDate;
import java.util.Objects;

public record TestRunStatusData(
        @JsonProperty("initialization_status") TestInitializationStatus initializationStatus,
        TestStepsData tests,
        @JsonProperty("next_run_type") RunType nextRunType,
        @JsonProperty("retest_due_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
        LocalDate retestDueAt
) {
    public TestRunStatusData {
        Objects.requireNonNull(initializationStatus);
        Objects.requireNonNull(tests);
    }
}

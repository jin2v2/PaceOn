package com.isixs.paceon.api.testrun.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record TestStepStatusData(
        TestStepStatus status,
        @JsonProperty("run_id") UUID runId,
        @JsonProperty("report_status") ReportStatus reportStatus,
        @JsonProperty("ended_at") @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant endedAt
) {
    public TestStepStatusData(TestStepStatus status, UUID runId) {
        this(status, runId, null, null);
    }

    public TestStepStatusData {
        Objects.requireNonNull(status);
    }
}

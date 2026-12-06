package com.isixs.paceon.api.report.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.type.RunType;

import java.util.Objects;
import java.util.UUID;

public record RunReportData(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("run_type")
        RunType runType,

        @JsonProperty("report_status")
        ReportStatus reportStatus,

        RunReportResult result,

        RunReportError error
) {
    public RunReportData {
        Objects.requireNonNull(runId);
        Objects.requireNonNull(runType);
        Objects.requireNonNull(reportStatus);
        if (reportStatus == ReportStatus.READY) {
            Objects.requireNonNull(result);
            if (error != null) {
                throw new IllegalArgumentException("READY report must not contain an error");
            }
        } else if (reportStatus == ReportStatus.FAILED) {
            Objects.requireNonNull(error);
            if (result != null) {
                throw new IllegalArgumentException("FAILED report must not contain a result");
            }
        } else if (result != null || error != null) {
            throw new IllegalArgumentException("Pending report must not contain a result or error");
        }
    }

    public static RunReportData pending(RunSession session) {
        return withoutResult(session, ReportStatus.PENDING, null);
    }

    public static RunReportData processing(RunSession session) {
        return withoutResult(session, ReportStatus.PROCESSING, null);
    }

    public static RunReportData ready(RunSession session, RunResult result) {
        Objects.requireNonNull(session);
        return new RunReportData(
                session.getRunUuid(),
                session.getRunType(),
                ReportStatus.READY,
                RunReportResult.from(result),
                null
        );
    }

    public static RunReportData failed(RunSession session) {
        return withoutResult(session, ReportStatus.FAILED, RunReportError.analysisFailed());
    }

    private static RunReportData withoutResult(
            RunSession session,
            ReportStatus status,
            RunReportError error
    ) {
        Objects.requireNonNull(session);
        return new RunReportData(
                session.getRunUuid(),
                session.getRunType(),
                status,
                null,
                error
        );
    }
}

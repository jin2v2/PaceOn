package com.isixs.paceon.api.report.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.running.repository.RunListRow;
import com.isixs.paceon.domain.running.type.RunType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RunListItem(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("run_type")
        RunType runType,

        @JsonProperty("report_status")
        ReportStatus reportStatus,

        @JsonProperty("started_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant startedAt,

        @JsonProperty("ended_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant endedAt,

        @JsonProperty("distance_m")
        BigDecimal distanceM,

        @JsonProperty("duration_s")
        Integer durationS,

        @JsonProperty("avg_pace_sec_per_km")
        Integer averagePaceSecondsPerKm,

        @JsonProperty("avg_hr_bpm")
        Short averageHeartRateBpm,

        @JsonProperty("created_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant createdAt
) {
    public RunListItem {
        Objects.requireNonNull(runId);
        Objects.requireNonNull(runType);
        Objects.requireNonNull(reportStatus);
        Objects.requireNonNull(createdAt);
        if (reportStatus == ReportStatus.READY) {
            Objects.requireNonNull(distanceM);
            Objects.requireNonNull(durationS);
        } else if (distanceM != null
                || durationS != null
                || averagePaceSecondsPerKm != null
                || averageHeartRateBpm != null) {
            throw new IllegalArgumentException("Non-ready run must not expose result metrics");
        }
    }

    public static RunListItem from(RunListRow row, ReportStatus status) {
        Objects.requireNonNull(row);
        Objects.requireNonNull(status);
        boolean ready = status == ReportStatus.READY;
        return new RunListItem(
                row.runId(),
                row.runType(),
                status,
                row.startedAt(),
                row.endedAt(),
                ready ? row.distanceM() : null,
                ready ? row.durationS() : null,
                ready ? row.averagePaceSecondsPerKm() : null,
                ready ? row.averageHeartRateBpm() : null,
                row.createdAt()
        );
    }
}

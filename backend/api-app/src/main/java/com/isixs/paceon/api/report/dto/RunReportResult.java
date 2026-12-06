package com.isixs.paceon.api.report.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.running.entity.RunResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record RunReportResult(
        @JsonProperty("distance_m")
        BigDecimal distanceM,

        @JsonProperty("elapsed_s")
        Integer elapsedS,

        @JsonProperty("duration_s")
        Integer durationS,

        @JsonProperty("avg_pace_sec_per_km")
        Integer averagePaceSecondsPerKm,

        @JsonProperty("avg_hr_bpm")
        Short averageHeartRateBpm,

        Map<String, Object> report,

        @JsonProperty("processed_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant processedAt
) {
    public RunReportResult {
        Objects.requireNonNull(distanceM);
        Objects.requireNonNull(elapsedS);
        Objects.requireNonNull(durationS);
        Objects.requireNonNull(report);
        Objects.requireNonNull(processedAt);
        report = Collections.unmodifiableMap(new LinkedHashMap<>(report));
    }

    public static RunReportResult from(RunResult result) {
        Objects.requireNonNull(result);
        return new RunReportResult(
                result.getDistanceM(),
                result.getElapsedS(),
                result.getDurationS(),
                result.getAveragePaceSecondsPerKm(),
                result.getAverageHeartRateBpm(),
                result.getReportJson(),
                result.getProcessedAt()
        );
    }
}

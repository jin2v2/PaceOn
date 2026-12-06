package com.isixs.paceon.api.report.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

public record WeeklyReportItem(
        @JsonProperty("week_start")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
        LocalDate weekStart,

        @JsonProperty("week_end")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
        LocalDate weekEnd,

        @JsonProperty("run_count")
        int runCount,

        @JsonProperty("distance_m")
        BigDecimal distanceM,

        @JsonProperty("duration_s")
        long durationS,

        @JsonProperty("avg_pace_sec_per_km")
        Integer averagePaceSecondsPerKm
) {
    public WeeklyReportItem {
        Objects.requireNonNull(weekStart);
        Objects.requireNonNull(weekEnd);
        Objects.requireNonNull(distanceM);
        if (weekEnd.isBefore(weekStart)) {
            throw new IllegalArgumentException("weekEnd must not be before weekStart");
        }
        if (runCount < 0 || distanceM.signum() < 0 || durationS < 0) {
            throw new IllegalArgumentException("weekly metrics must be non-negative");
        }
        if (averagePaceSecondsPerKm != null && averagePaceSecondsPerKm <= 0) {
            throw new IllegalArgumentException("average pace must be positive");
        }
    }
}

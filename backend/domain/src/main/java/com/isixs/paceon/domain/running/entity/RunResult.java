package com.isixs.paceon.domain.running.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Entity
@Table(name = "run_results")
public class RunResult {

    @Id
    @Column(name = "run_session_id", nullable = false, updatable = false)
    private Long runSessionId;

    @Column(name = "distance_m", nullable = false, precision = 10, scale = 2)
    private BigDecimal distanceM;

    @Column(name = "elapsed_s", nullable = false)
    private Integer elapsedS;

    @Column(name = "duration_s", nullable = false)
    private Integer durationS;

    @Column(name = "avg_pace_sec_per_km")
    private Integer averagePaceSecondsPerKm;

    @Column(name = "avg_hr_bpm")
    private Short averageHeartRateBpm;

    @Column(name = "best_1km_pace")
    private Integer best1KmPace;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "report_json", nullable = false)
    private Map<String, Object> reportJson;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected RunResult() {
    }

    private RunResult(
            Long runSessionId,
            BigDecimal distanceM,
            Integer elapsedS,
            Integer durationS,
            Integer averagePaceSecondsPerKm,
            Short averageHeartRateBpm,
            Integer best1KmPace,
            Map<String, Object> reportJson,
            Instant processedAt
    ) {
        this.runSessionId = Objects.requireNonNull(runSessionId);
        this.distanceM = Objects.requireNonNull(distanceM);
        this.elapsedS = Objects.requireNonNull(elapsedS);
        this.durationS = Objects.requireNonNull(durationS);
        this.averagePaceSecondsPerKm = averagePaceSecondsPerKm;
        this.averageHeartRateBpm = averageHeartRateBpm;
        this.best1KmPace = best1KmPace;
        this.reportJson = Map.copyOf(Objects.requireNonNull(reportJson));
        this.processedAt = Objects.requireNonNull(processedAt);
    }

    public static RunResult create(
            Long runSessionId,
            BigDecimal distanceM,
            Integer elapsedS,
            Integer durationS,
            Integer averagePaceSecondsPerKm,
            Short averageHeartRateBpm,
            Map<String, Object> reportJson,
            Instant processedAt
    ) {
        return new RunResult(
                runSessionId,
                distanceM,
                elapsedS,
                durationS,
                averagePaceSecondsPerKm,
                averageHeartRateBpm,
                null,
                reportJson,
                processedAt
        );
    }

    public static RunResult create(
            Long runSessionId,
            BigDecimal distanceM,
            Integer elapsedS,
            Integer durationS,
            Integer averagePaceSecondsPerKm,
            Short averageHeartRateBpm,
            Integer best1KmPace,
            Map<String, Object> reportJson,
            Instant processedAt
    ) {
        return new RunResult(
                runSessionId,
                distanceM,
                elapsedS,
                durationS,
                averagePaceSecondsPerKm,
                averageHeartRateBpm,
                best1KmPace,
                reportJson,
                processedAt
        );
    }

    public Long getRunSessionId() {
        return runSessionId;
    }

    public BigDecimal getDistanceM() {
        return distanceM;
    }

    public Integer getElapsedS() {
        return elapsedS;
    }

    public Integer getDurationS() {
        return durationS;
    }

    public Integer getAveragePaceSecondsPerKm() {
        return averagePaceSecondsPerKm;
    }

    public Short getAverageHeartRateBpm() {
        return averageHeartRateBpm;
    }

    public Integer getBest1KmPace() {
        return best1KmPace;
    }

    public Map<String, Object> getReportJson() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(reportJson)
        ));
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}

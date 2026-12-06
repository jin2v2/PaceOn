package com.isixs.paceon.api.prescription.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.domain.prescription.type.SegmentType;
import com.isixs.paceon.domain.prescription.type.Zone;

import java.util.List;
import java.util.Objects;
import java.util.Set;

public record PrescriptionModelPlan(
        @JsonProperty("requested_zone") Zone requestedZone,
        @JsonProperty("built_zone") Zone builtZone,
        @JsonProperty("available_min") Integer availableMin,
        @JsonProperty("target_distance_m") Integer targetDistanceM,
        Boolean capped,
        List<String> flags,
        List<Segment> segments,
        @JsonProperty("model_context") JsonNode modelContext
) {
    private static final Set<String> REQUIRED_CONTEXT_FIELDS = Set.of(
            "user_id",
            "requested_zone",
            "zone",
            "available_min",
            "total_min",
            "dist_km",
            "avg_pace_sec_km",
            "capped",
            "flags",
            "confidence",
            "algo_version",
            "config_hash",
            "segments",
            "state_snapshot"
    );

    public PrescriptionModelPlan {
        Objects.requireNonNull(requestedZone);
        Objects.requireNonNull(builtZone);
        if (availableMin == null || availableMin < 1 || availableMin > 240) {
            throw new IllegalArgumentException("invalid available_min");
        }
        if (targetDistanceM == null || targetDistanceM < 0) {
            throw new IllegalArgumentException("invalid target_distance_m");
        }
        Objects.requireNonNull(capped);
        flags = List.copyOf(Objects.requireNonNull(flags));
        segments = List.copyOf(Objects.requireNonNull(segments));
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("segments must not be empty");
        }
        for (int index = 0; index < segments.size(); index++) {
            if (segments.get(index).segmentNo() != index) {
                throw new IllegalArgumentException("segment_no must be contiguous from zero");
            }
        }
        if (modelContext == null || !modelContext.isObject()) {
            throw new IllegalArgumentException("model_context must be an object");
        }
        for (String field : REQUIRED_CONTEXT_FIELDS) {
            if (!modelContext.has(field)) {
                throw new IllegalArgumentException("model_context is missing " + field);
            }
        }
        if (!modelContext.path("segments").isArray()
                || !modelContext.path("state_snapshot").isObject()) {
            throw new IllegalArgumentException("model_context contains invalid structures");
        }
        modelContext = modelContext.deepCopy();
    }

    public record Segment(
            @JsonProperty("segment_no") Integer segmentNo,
            @JsonProperty("segment_type") SegmentType segmentType,
            @JsonProperty("duration_s") Integer durationS,
            @JsonProperty("target_pace_sec_per_km") Integer targetPaceSecondsPerKm,
            @JsonProperty("target_hr_bpm") Integer targetHeartRateBpm
    ) {
        public Segment {
            if (segmentNo == null || segmentNo < 0 || segmentNo > Short.MAX_VALUE) {
                throw new IllegalArgumentException("invalid segment_no");
            }
            Objects.requireNonNull(segmentType);
            if (durationS == null || durationS < 1) {
                throw new IllegalArgumentException("invalid duration_s");
            }
            if (targetPaceSecondsPerKm == null || targetPaceSecondsPerKm < 1) {
                throw new IllegalArgumentException("invalid target_pace_sec_per_km");
            }
            if (targetHeartRateBpm != null
                    && (targetHeartRateBpm < 1 || targetHeartRateBpm > Short.MAX_VALUE)) {
                throw new IllegalArgumentException("invalid target_hr_bpm");
            }
        }
    }
}

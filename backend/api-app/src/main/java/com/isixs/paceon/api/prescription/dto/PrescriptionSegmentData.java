package com.isixs.paceon.api.prescription.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.prescription.entity.PrescriptionSegment;
import com.isixs.paceon.domain.prescription.type.SegmentType;

public record PrescriptionSegmentData(
        @JsonProperty("segment_no")
        int segmentNo,

        @JsonProperty("segment_type")
        SegmentType segmentType,

        @JsonProperty("duration_s")
        int durationS,

        @JsonProperty("target_pace_sec_per_km")
        int targetPaceSecondsPerKm,

        @JsonProperty("target_hr_bpm")
        Short targetHeartRateBpm
) {
    public static PrescriptionSegmentData from(PrescriptionSegment segment) {
        return new PrescriptionSegmentData(
                segment.getSegmentNo(),
                segment.getSegmentType(),
                segment.getDurationS(),
                segment.getTargetPaceSecondsPerKm(),
                segment.getTargetHeartRateBpm()
        );
    }
}

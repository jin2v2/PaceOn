package com.isixs.paceon.api.prescription.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.entity.PrescriptionSegment;
import com.isixs.paceon.domain.prescription.type.Zone;

import java.time.Instant;
import java.util.List;

public record PrescriptionData(
        @JsonProperty("prescription_id")
        long prescriptionId,

        @JsonProperty("requested_zone")
        Zone requestedZone,

        @JsonProperty("built_zone")
        Zone builtZone,

        @JsonProperty("available_min")
        int availableMin,

        @JsonProperty("target_distance_m")
        int targetDistanceM,

        boolean capped,

        List<String> flags,

        List<PrescriptionSegmentData> segments,

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @JsonProperty("created_at")
        Instant createdAt
) {
    public PrescriptionData {
        flags = List.copyOf(flags);
        segments = List.copyOf(segments);
    }

    public static PrescriptionData from(
            Prescription prescription,
            List<PrescriptionSegment> segments
    ) {
        return new PrescriptionData(
                prescription.getId(),
                prescription.getRequestedZone(),
                prescription.getBuiltZone(),
                prescription.getAvailableMin(),
                prescription.getTargetDistanceM(),
                prescription.isCapped(),
                prescription.getFlags(),
                segments.stream().map(PrescriptionSegmentData::from).toList(),
                prescription.getCreatedAt()
        );
    }
}

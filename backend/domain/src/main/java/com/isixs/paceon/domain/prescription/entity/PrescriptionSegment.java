package com.isixs.paceon.domain.prescription.entity;

import com.isixs.paceon.domain.prescription.type.SegmentType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.util.Objects;

@Entity
@IdClass(PrescriptionSegmentId.class)
@Table(name = "prescription_segments")
public class PrescriptionSegment {

    @Id
    @Column(name = "prescription_id", nullable = false, updatable = false)
    private Long prescriptionId;

    @Id
    @Column(name = "segment_no", nullable = false, updatable = false)
    private Short segmentNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "segment_type", nullable = false, updatable = false, length = 8)
    private SegmentType segmentType;

    @Column(name = "duration_s", nullable = false, updatable = false)
    private Integer durationS;

    @Column(name = "target_pace_sec_per_km", nullable = false, updatable = false)
    private Integer targetPaceSecondsPerKm;

    @Column(name = "target_hr_bpm", updatable = false)
    private Short targetHeartRateBpm;

    protected PrescriptionSegment() {
    }

    private PrescriptionSegment(
            Long prescriptionId,
            Short segmentNo,
            SegmentType segmentType,
            Integer durationS,
            Integer targetPaceSecondsPerKm,
            Short targetHeartRateBpm
    ) {
        if (prescriptionId == null || prescriptionId < 1) {
            throw new IllegalArgumentException("prescriptionId must be positive");
        }
        if (segmentNo == null || segmentNo < 0) {
            throw new IllegalArgumentException("segmentNo must be non-negative");
        }
        if (durationS == null || durationS < 1) {
            throw new IllegalArgumentException("durationS must be positive");
        }
        if (targetPaceSecondsPerKm == null || targetPaceSecondsPerKm < 1) {
            throw new IllegalArgumentException("targetPaceSecondsPerKm must be positive");
        }
        if (targetHeartRateBpm != null && targetHeartRateBpm < 1) {
            throw new IllegalArgumentException("targetHeartRateBpm must be positive");
        }

        this.prescriptionId = prescriptionId;
        this.segmentNo = segmentNo;
        this.segmentType = Objects.requireNonNull(segmentType);
        this.durationS = durationS;
        this.targetPaceSecondsPerKm = targetPaceSecondsPerKm;
        this.targetHeartRateBpm = targetHeartRateBpm;
    }

    public static PrescriptionSegment create(
            Long prescriptionId,
            Short segmentNo,
            SegmentType segmentType,
            Integer durationS,
            Integer targetPaceSecondsPerKm,
            Short targetHeartRateBpm
    ) {
        return new PrescriptionSegment(
                prescriptionId,
                segmentNo,
                segmentType,
                durationS,
                targetPaceSecondsPerKm,
                targetHeartRateBpm
        );
    }

    public Long getPrescriptionId() { return prescriptionId; }
    public Short getSegmentNo() { return segmentNo; }
    public SegmentType getSegmentType() { return segmentType; }
    public Integer getDurationS() { return durationS; }
    public Integer getTargetPaceSecondsPerKm() { return targetPaceSecondsPerKm; }
    public Short getTargetHeartRateBpm() { return targetHeartRateBpm; }
}

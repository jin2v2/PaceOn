package com.isixs.paceon.domain.prescription.entity;

import java.io.Serializable;
import java.util.Objects;

public class PrescriptionSegmentId implements Serializable {

    private Long prescriptionId;
    private Short segmentNo;

    public PrescriptionSegmentId() {
    }

    public PrescriptionSegmentId(Long prescriptionId, Short segmentNo) {
        this.prescriptionId = prescriptionId;
        this.segmentNo = segmentNo;
    }

    public Long getPrescriptionId() { return prescriptionId; }
    public Short getSegmentNo() { return segmentNo; }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        if (!(object instanceof PrescriptionSegmentId that)) return false;
        return Objects.equals(prescriptionId, that.prescriptionId)
                && Objects.equals(segmentNo, that.segmentNo);
    }

    @Override
    public int hashCode() {
        return Objects.hash(prescriptionId, segmentNo);
    }
}

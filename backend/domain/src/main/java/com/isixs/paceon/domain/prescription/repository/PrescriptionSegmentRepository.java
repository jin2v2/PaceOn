package com.isixs.paceon.domain.prescription.repository;

import com.isixs.paceon.domain.prescription.entity.PrescriptionSegment;
import com.isixs.paceon.domain.prescription.entity.PrescriptionSegmentId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PrescriptionSegmentRepository extends JpaRepository<PrescriptionSegment, PrescriptionSegmentId> {
    List<PrescriptionSegment> findByPrescriptionIdOrderBySegmentNoAsc(Long prescriptionId);
}

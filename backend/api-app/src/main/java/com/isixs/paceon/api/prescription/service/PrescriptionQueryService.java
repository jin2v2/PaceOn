package com.isixs.paceon.api.prescription.service;

import com.isixs.paceon.api.prescription.dto.PrescriptionData;
import com.isixs.paceon.api.prescription.exception.PrescriptionApiException;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.repository.PrescriptionSegmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
public class PrescriptionQueryService {

    private final PrescriptionRepository prescriptions;
    private final PrescriptionSegmentRepository segments;

    public PrescriptionQueryService(
            PrescriptionRepository prescriptions,
            PrescriptionSegmentRepository segments
    ) {
        this.prescriptions = prescriptions;
        this.segments = segments;
    }

    @Transactional(readOnly = true)
    public PrescriptionData get(Integer userId, Long prescriptionId) {
        Objects.requireNonNull(userId);
        if (prescriptionId == null || prescriptionId < 1) {
            throw PrescriptionApiException.invalidRequest("prescription_id는 양수여야 합니다.");
        }

        var prescription = prescriptions.findByIdAndUserId(prescriptionId, userId)
                .orElseThrow(PrescriptionApiException::prescriptionNotFound);
        var savedSegments = segments.findByPrescriptionIdOrderBySegmentNoAsc(prescriptionId);
        if (savedSegments.isEmpty()) {
            throw PrescriptionApiException.inconsistentStoredPrescription();
        }
        return PrescriptionData.from(prescription, savedSegments);
    }
}

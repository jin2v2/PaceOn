package com.isixs.paceon.api.prescription.service;

import com.isixs.paceon.api.prescription.client.PrescriptionModelPlan;
import com.isixs.paceon.api.prescription.dto.PrescriptionData;
import com.isixs.paceon.api.prescription.repository.PrescriptionContextRegistrar;
import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.entity.PrescriptionSegment;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.repository.PrescriptionSegmentRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Service
public class PrescriptionPersistenceService {

    private final PrescriptionRepository prescriptions;
    private final PrescriptionSegmentRepository segments;
    private final PrescriptionContextRegistrar contextRegistrar;
    private final Clock clock;

    public PrescriptionPersistenceService(
            PrescriptionRepository prescriptions,
            PrescriptionSegmentRepository segments,
            PrescriptionContextRegistrar contextRegistrar,
            Clock clock
    ) {
        this.prescriptions = prescriptions;
        this.segments = segments;
        this.contextRegistrar = contextRegistrar;
        this.clock = clock;
    }

    @Transactional
    public PrescriptionData save(
            Integer userId,
            PrescriptionModelPlan plan,
            PrescriptionRequestHashes hashes
    ) {
        Instant createdAt = clock.instant();
        Prescription prescription = Prescription.create(
                userId,
                plan.requestedZone(),
                plan.builtZone(),
                (short) plan.availableMin().intValue(),
                plan.targetDistanceM(),
                plan.capped(),
                plan.flags(),
                hashes.keyHash(),
                hashes.fingerprint(),
                createdAt
        );

        try {
            prescriptions.saveAndFlush(prescription);
        } catch (DataIntegrityViolationException exception) {
            if (hasConstraint(exception, Prescription.IDEMPOTENCY_UNIQUE_INDEX)) {
                throw new DuplicatePrescriptionRequestException(exception);
            }
            throw exception;
        }

        List<PrescriptionSegment> savedSegments = plan.segments().stream()
                .map(segment -> PrescriptionSegment.create(
                        prescription.getId(),
                        (short) segment.segmentNo().intValue(),
                        segment.segmentType(),
                        segment.durationS(),
                        segment.targetPaceSecondsPerKm(),
                        segment.targetHeartRateBpm() == null
                                ? null
                                : (short) segment.targetHeartRateBpm().intValue()
                ))
                .toList();
        segments.saveAllAndFlush(savedSegments);
        contextRegistrar.register(userId, prescription.getId(), createdAt, plan.modelContext());
        return PrescriptionData.from(prescription, savedSegments);
    }

    private boolean hasConstraint(Throwable throwable, String constraintName) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ConstraintViolationException violation
                    && constraintName.equals(violation.getConstraintName())) {
                return true;
            }
            if (current.getMessage() != null && current.getMessage().contains(constraintName)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}

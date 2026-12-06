package com.isixs.paceon.api.prescription.service;

import com.isixs.paceon.api.prescription.client.PrescriptionModelClient;
import com.isixs.paceon.api.prescription.client.PrescriptionModelException;
import com.isixs.paceon.api.prescription.client.PrescriptionModelPlan;
import com.isixs.paceon.api.prescription.client.PrescriptionModelRequest;
import com.isixs.paceon.api.prescription.dto.PrescriptionCreateRequest;
import com.isixs.paceon.api.prescription.dto.PrescriptionData;
import com.isixs.paceon.api.prescription.exception.PrescriptionApiException;
import com.isixs.paceon.api.testrun.service.InitialTestReadinessService;
import com.isixs.paceon.domain.prescription.entity.Prescription;
import com.isixs.paceon.domain.prescription.repository.PrescriptionRepository;
import com.isixs.paceon.domain.prescription.repository.PrescriptionSegmentRepository;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class PrescriptionCreationService {

    private static final Set<String> REQUIRED_RUNNER_STATE_FIELDS = Set.of(
            "vdot",
            "hrmax",
            "longest_30d_km",
            "weekly_km_prev",
            "weekly_km_cur",
            "confidence"
    );

    private final UserRepository users;
    private final InitialTestReadinessService readinessService;
    private final PrescriptionRepository prescriptions;
    private final PrescriptionSegmentRepository segments;
    private final PrescriptionModelClient modelClient;
    private final PrescriptionPersistenceService persistence;

    public PrescriptionCreationService(
            UserRepository users,
            InitialTestReadinessService readinessService,
            PrescriptionRepository prescriptions,
            PrescriptionSegmentRepository segments,
            PrescriptionModelClient modelClient,
            PrescriptionPersistenceService persistence
    ) {
        this.users = users;
        this.readinessService = readinessService;
        this.prescriptions = prescriptions;
        this.segments = segments;
        this.modelClient = modelClient;
        this.persistence = persistence;
    }

    public PrescriptionData create(
            Integer userId,
            String idempotencyKey,
            PrescriptionCreateRequest request
    ) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(request);
        PrescriptionRequestHashes hashes = PrescriptionRequestHashes.from(
                userId,
                idempotencyKey,
                request
        );

        User user = users.findById(userId)
                .filter(User::isActive)
                .orElseThrow(PrescriptionApiException::profileIncomplete);

        PrescriptionData replay = findReplay(userId, hashes);
        if (replay != null) {
            return replay;
        }

        validateProfile(user);

        Map<String, Object> runnerState = readinessService.inspect(userId)
                .readyRunnerState()
                .map(RunnerStateCurrent::getStateJson)
                .filter(state -> state.keySet().containsAll(REQUIRED_RUNNER_STATE_FIELDS))
                .orElseThrow(PrescriptionApiException::runnerStateNotReady);

        PrescriptionModelRequest modelRequest = new PrescriptionModelRequest(
                UUID.randomUUID(),
                userId,
                request.requestedZone(),
                request.availableMin(),
                new PrescriptionModelRequest.Profile(
                        user.getBirthYear(),
                        user.getHeightCm(),
                        user.getWeightKg(),
                        user.isConsentGranted()
                ),
                runnerState
        );

        PrescriptionModelPlan plan;
        try {
            plan = modelClient.build(modelRequest);
        } catch (PrescriptionModelException exception) {
            throw PrescriptionApiException.fromModel(exception);
        }
        if (plan.requestedZone() != request.requestedZone()
                || !plan.availableMin().equals(request.availableMin())
                || !Integer.toString(userId).equals(plan.modelContext().path("user_id").asText())) {
            throw PrescriptionApiException.fromModel(new PrescriptionModelException(
                    503,
                    "MODEL_INVALID_RESPONSE",
                    "Model response does not match the request"
            ));
        }

        try {
            return persistence.save(userId, plan, hashes);
        } catch (DuplicatePrescriptionRequestException exception) {
            PrescriptionData concurrentReplay = findReplay(userId, hashes);
            if (concurrentReplay != null) {
                return concurrentReplay;
            }
            throw exception;
        }
    }

    private void validateProfile(User user) {
        if (!user.isProfileCompleted()
                || user.getBirthYear() == null
                || user.getHeightCm() == null
                || user.getWeightKg() == null) {
            throw PrescriptionApiException.profileIncomplete();
        }
        if (!user.isConsentGranted()) {
            throw PrescriptionApiException.heartRateConsentRequired();
        }
    }

    private PrescriptionData findReplay(
            Integer userId,
            PrescriptionRequestHashes hashes
    ) {
        if (!hashes.present()) {
            return null;
        }
        Prescription existing = prescriptions
                .findByUserIdAndIdempotencyKeyHash(userId, hashes.keyHash())
                .orElse(null);
        if (existing == null) {
            return null;
        }
        if (!Objects.equals(existing.getRequestFingerprint(), hashes.fingerprint())) {
            throw PrescriptionApiException.idempotencyConflict();
        }
        var savedSegments = segments.findByPrescriptionIdOrderBySegmentNoAsc(existing.getId());
        if (savedSegments.isEmpty()) {
            throw PrescriptionApiException.inconsistentStoredPrescription();
        }
        return PrescriptionData.from(existing, savedSegments);
    }
}

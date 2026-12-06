package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.RunCreateRequest;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.PrescriptionReader;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

@Service
public class RunService {

    private final RunSessionRepository runSessionRepository;
    private final PrescriptionReader prescriptionReader;

    public RunService(
            RunSessionRepository runSessionRepository,
            PrescriptionReader prescriptionReader
    ) {
        this.runSessionRepository = runSessionRepository;
        this.prescriptionReader = prescriptionReader;
    }

    @Transactional
    public RunSession create(Integer userId, RunCreateRequest request) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(request);

        if (runSessionRepository.existsByRunUuid(request.runId())) {
            throw RunApiException.duplicateRunId();
        }

        validateRunType(userId, request);

        RunSession runSession = RunSession.create(
                userId,
                request.prescriptionId(),
                request.runId(),
                request.runType(),
                Instant.now()
        );

        try {
            return runSessionRepository.saveAndFlush(runSession);
        } catch (DataIntegrityViolationException exception) {
            Optional<String> constraintName = findConstraintName(exception);

            if (constraintName.filter(RunSession.RUN_UUID_UNIQUE_CONSTRAINT::equals).isPresent()) {
                throw RunApiException.duplicateRunId();
            }
            if (constraintName.filter(RunSession.PRESCRIPTION_UNIQUE_CONSTRAINT::equals).isPresent()) {
                throw RunApiException.prescriptionAlreadyUsed();
            }
            throw exception;
        }
    }

    private void validateRunType(Integer userId, RunCreateRequest request) {
        if (request.runType() == RunType.DAILY) {
            validateDailyRun(userId, request.prescriptionId());
            return;
        }

        if (request.prescriptionId() != null) {
            throw RunApiException.prescriptionNotAllowed();
        }

        validateTestSequence(userId, request.runType());
    }

    private void validateDailyRun(Integer userId, Long prescriptionId) {
        if (prescriptionId == null) {
            throw RunApiException.prescriptionRequired();
        }

        Integer ownerUserId = prescriptionReader.findOwnerUserId(prescriptionId)
                .orElseThrow(RunApiException::prescriptionNotFound);

        if (!ownerUserId.equals(userId)) {
            throw RunApiException.prescriptionForbidden();
        }

        if (runSessionRepository.existsByPrescriptionId(prescriptionId)) {
            throw RunApiException.prescriptionAlreadyUsed();
        }
    }

    private void validateTestSequence(Integer userId, RunType runType) {
        RunType prerequisite = switch (runType) {
            case TEST_EASY20 -> null;
            case TEST_6MIN -> RunType.TEST_EASY20;
            case TEST_12MIN -> RunType.TEST_6MIN;
            case RETEST_12MIN -> RunType.TEST_12MIN;
            case DAILY -> throw new IllegalArgumentException("DAILY is not a test run");
        };

        if (prerequisite == null) {
            return;
        }

        boolean prerequisiteCompleted = runSessionRepository
                .existsByUserIdAndRunTypeAndStatus(userId, prerequisite, RunStatus.COMPLETED);

        if (!prerequisiteCompleted) {
            throw RunApiException.invalidTestSequence();
        }
    }

    private Optional<String> findConstraintName(Throwable throwable) {
        Throwable current = throwable;

        while (current != null) {
            if (current instanceof org.hibernate.exception.ConstraintViolationException violation
                    && violation.getConstraintName() != null) {
                return Optional.of(violation.getConstraintName());
            }

            String message = current.getMessage();
            if (message != null) {
                if (message.contains(RunSession.RUN_UUID_UNIQUE_CONSTRAINT)) {
                    return Optional.of(RunSession.RUN_UUID_UNIQUE_CONSTRAINT);
                }
                if (message.contains(RunSession.PRESCRIPTION_UNIQUE_CONSTRAINT)) {
                    return Optional.of(RunSession.PRESCRIPTION_UNIQUE_CONSTRAINT);
                }
            }

            current = current.getCause();
        }

        return Optional.empty();
    }
}

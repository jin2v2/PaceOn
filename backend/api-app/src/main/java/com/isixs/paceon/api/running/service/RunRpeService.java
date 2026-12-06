package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.RunRpeData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunReprocessPublisher;
import com.isixs.paceon.domain.running.repository.RunResultReader;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RpeRegistrationResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class RunRpeService {

    private final RunSessionRepository runSessionRepository;
    private final RunResultReader runResultReader;
    private final RunReprocessPublisher runReprocessPublisher;

    public RunRpeService(
            RunSessionRepository runSessionRepository,
            RunResultReader runResultReader,
            RunReprocessPublisher runReprocessPublisher
    ) {
        this.runSessionRepository = runSessionRepository;
        this.runResultReader = runResultReader;
        this.runReprocessPublisher = runReprocessPublisher;
    }

    @Transactional
    public RunRpeData store(Integer userId, UUID runId, short rpe) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);

        RunSession runSession = runSessionRepository
                .findOwnedByRunUuidForUpdate(runId, userId)
                .orElseThrow(RunApiException::runNotFound);
        Long runSessionId = Objects.requireNonNull(
                runSession.getId(),
                "영속화된 러닝 세션에 ID가 없습니다."
        );

        RpeRegistrationResult registration = runSession.registerRpe(rpe);
        if (registration == RpeRegistrationResult.CONFLICT) {
            throw RunApiException.rpeConflict();
        }
        if (registration == RpeRegistrationResult.STORED) {
            runSessionRepository.saveAndFlush(runSession);
        }

        boolean reprocessing = runResultReader.existsByRunSessionId(runSessionId);
        if (reprocessing) {
            publishAfterCommit(runId, runSessionId, userId, Instant.now());
        }

        return new RunRpeData(runId, rpe, reprocessing);
    }

    private void publishAfterCommit(
            UUID runId,
            Long runSessionId,
            Integer userId,
            Instant requestedAt
    ) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            runReprocessPublisher.publishRpeArrived(
                    runId,
                    runSessionId,
                    userId,
                    requestedAt
            );
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                runReprocessPublisher.publishRpeArrived(
                        runId,
                        runSessionId,
                        userId,
                        requestedAt
                );
            }
        });
    }
}

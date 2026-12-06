package com.isixs.paceon.api.running.service;

import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunEndedPublisher;
import com.isixs.paceon.domain.running.repository.RunResultReader;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

@Component
@ConditionalOnProperty(
        name = "paceon.running.recovery.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class RunEndedRecoveryTask {

    private static final Logger log = LoggerFactory.getLogger(RunEndedRecoveryTask.class);

    private final RunSessionRepository runSessionRepository;
    private final RunResultReader runResultReader;
    private final RunEndedPublisher runEndedPublisher;
    private final RunEndedRecoveryLock recoveryLock;
    private final Duration gracePeriod;
    private final Duration maxAge;
    private final int batchSize;
    private final AtomicLong lastScannedId = new AtomicLong(0L);

    public RunEndedRecoveryTask(
            RunSessionRepository runSessionRepository,
            RunResultReader runResultReader,
            RunEndedPublisher runEndedPublisher,
            RunEndedRecoveryLock recoveryLock,
            @Value("${paceon.running.recovery.grace-period:1m}") Duration gracePeriod,
            @Value("${paceon.running.recovery.max-age:24h}") Duration maxAge,
            @Value("${paceon.running.recovery.batch-size:100}") int batchSize
    ) {
        if (gracePeriod == null || gracePeriod.isNegative()) {
            throw new IllegalArgumentException("run.ended recovery grace period must not be negative");
        }
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("run.ended recovery batch size must be between 1 and 1000");
        }
        if (maxAge == null || maxAge.isZero() || maxAge.isNegative()) {
            throw new IllegalArgumentException("run.ended recovery max age must be positive");
        }
        this.runSessionRepository = runSessionRepository;
        this.runResultReader = runResultReader;
        this.runEndedPublisher = runEndedPublisher;
        this.recoveryLock = recoveryLock;
        this.gracePeriod = gracePeriod;
        this.maxAge = maxAge;
        this.batchSize = batchSize;
    }

    @Scheduled(
            fixedDelayString = "${paceon.running.recovery.fixed-delay:1m}",
            initialDelayString = "${paceon.running.recovery.initial-delay:1m}"
    )
    public void republishMissingResults() {
        recoveryLock.executeWithLock(this::republishNextBatch);
    }

    private void republishNextBatch() {
        Instant cutoff = Instant.now().minus(gracePeriod);
        Instant earliest = cutoff.minus(maxAge);
        List<RunSession> sessions = findBatch(earliest, cutoff, lastScannedId.get());
        if (sessions.isEmpty() && lastScannedId.get() != 0L) {
            lastScannedId.set(0L);
            sessions = findBatch(earliest, cutoff, 0L);
        }
        if (sessions.isEmpty()) {
            return;
        }

        for (RunSession session : sessions) {
            republishIfResultMissing(session);
            lastScannedId.set(Objects.requireNonNull(session.getId()));
        }
    }

    private List<RunSession> findBatch(Instant earliest, Instant cutoff, long idAfter) {
        return runSessionRepository
                .findRecoverableEndedSessions(
                        RunStatus.ENDED,
                        earliest,
                        cutoff,
                        idAfter,
                        PageRequest.of(0, batchSize)
                );
    }

    private void republishIfResultMissing(RunSession session) {
        Long runSessionId = session.getId();
        try {
            if (runSessionId == null || runResultReader.existsByRunSessionId(runSessionId)) {
                return;
            }
            runEndedPublisher.publishStreamComplete(
                    Objects.requireNonNull(session.getRunUuid()),
                    runSessionId,
                    Objects.requireNonNull(session.getUserId()),
                    Objects.requireNonNull(session.getEndedAt()),
                    Objects.requireNonNull(session.getLastSequence()),
                    Objects.requireNonNull(session.getExpectedSampleCount())
            );
        } catch (RuntimeException exception) {
            log.warn("run.ended recovery failed for run_session_id={}", runSessionId, exception);
        }
    }
}

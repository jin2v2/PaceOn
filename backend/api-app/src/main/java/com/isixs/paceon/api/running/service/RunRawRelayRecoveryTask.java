package com.isixs.paceon.api.running.service;

import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunChunkRelayCandidate;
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
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnProperty(
        name = "paceon.running.raw-relay.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class RunRawRelayRecoveryTask {

    private static final Logger log = LoggerFactory.getLogger(RunRawRelayRecoveryTask.class);

    private final RunChunkRepository runChunkRepository;
    private final RunRawRelayService runRawRelayService;
    private final RunRawRelayRecoveryLock recoveryLock;
    private final Duration gracePeriod;
    private final int batchSize;
    private final AtomicInteger nextPage = new AtomicInteger(0);

    public RunRawRelayRecoveryTask(
            RunChunkRepository runChunkRepository,
            RunRawRelayService runRawRelayService,
            RunRawRelayRecoveryLock recoveryLock,
            @Value("${paceon.running.raw-relay.grace-period:10s}") Duration gracePeriod,
            @Value("${paceon.running.raw-relay.batch-size:100}") int batchSize
    ) {
        if (gracePeriod == null || gracePeriod.isNegative()) {
            throw new IllegalArgumentException("run.raw relay grace period must not be negative");
        }
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("run.raw relay batch size must be between 1 and 1000");
        }
        this.runChunkRepository = runChunkRepository;
        this.runRawRelayService = runRawRelayService;
        this.recoveryLock = recoveryLock;
        this.gracePeriod = gracePeriod;
        this.batchSize = batchSize;
    }

    @Scheduled(
            fixedDelayString = "${paceon.running.raw-relay.fixed-delay:1m}",
            initialDelayString = "${paceon.running.raw-relay.initial-delay:1m}"
    )
    public void relayPendingChunks() {
        recoveryLock.executeWithLock(this::relayNextPage);
    }

    private void relayNextPage() {
        Instant cutoff = Instant.now().minus(gracePeriod);
        int page = nextPage.get();
        List<RunChunkRelayCandidate> candidates = findPage(cutoff, page);
        if (candidates.isEmpty() && page > 0) {
            page = 0;
            candidates = findPage(cutoff, page);
        }
        if (candidates.isEmpty()) {
            nextPage.set(0);
            return;
        }

        for (RunChunkRelayCandidate candidate : candidates) {
            try {
                runRawRelayService.relay(candidate.getRunSessionId(), candidate.getBatchId());
            } catch (RuntimeException exception) {
                log.warn(
                        "run.raw relay recovery failed for run_session_id={}, batch_id={}",
                        candidate.getRunSessionId(),
                        candidate.getBatchId(),
                        exception
                );
            }
        }
        nextPage.set(candidates.size() < batchSize ? 0 : page + 1);
    }

    private List<RunChunkRelayCandidate> findPage(Instant cutoff, int page) {
        return runChunkRepository.findPendingRelayCandidates(
                cutoff,
                PageRequest.of(page, batchSize)
        );
    }
}

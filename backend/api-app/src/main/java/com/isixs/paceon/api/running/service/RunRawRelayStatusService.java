package com.isixs.paceon.api.running.service;

import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class RunRawRelayStatusService {

    private final RunChunkRepository runChunkRepository;

    public RunRawRelayStatusService(RunChunkRepository runChunkRepository) {
        this.runChunkRepository = runChunkRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markRelayed(Long runSessionId, UUID batchId) {
        runChunkRepository.markRelayedIfPending(runSessionId, batchId, Instant.now());
    }
}

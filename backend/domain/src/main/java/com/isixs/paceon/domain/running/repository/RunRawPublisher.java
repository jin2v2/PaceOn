package com.isixs.paceon.domain.running.repository;

import java.time.Instant;
import java.util.UUID;

public interface RunRawPublisher {

    void publish(
            UUID runId,
            Long runSessionId,
            Integer userId,
            UUID batchId,
            Long sequenceStart,
            Long sequenceEnd,
            Integer sampleCount,
            byte[] rawBatch,
            Instant receivedAt
    );
}

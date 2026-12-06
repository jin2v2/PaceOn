package com.isixs.paceon.domain.running.repository;

import java.time.Instant;
import java.util.UUID;

public interface RunEndedPublisher {

    void publishStreamComplete(
            UUID runId,
            Long runSessionId,
            Integer userId,
            Instant endedAt,
            long lastSequence,
            int totalSampleCount
    );
}

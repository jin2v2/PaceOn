package com.isixs.paceon.domain.running.repository;

import java.time.Instant;
import java.util.UUID;

public interface RunReprocessPublisher {

    void publishRpeArrived(
            UUID runId,
            Long runSessionId,
            Integer userId,
            Instant requestedAt
    );
}

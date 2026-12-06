package com.isixs.paceon.api.running.idempotency;

import java.util.UUID;

public interface RunEventIdempotencyStore {

    RunEventIdempotencyClaim claim(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            String requestFingerprint,
            int acceptedCount
    );

    void complete(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            String requestFingerprint,
            int acceptedCount
    );

    void release(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            String requestFingerprint
    );
}

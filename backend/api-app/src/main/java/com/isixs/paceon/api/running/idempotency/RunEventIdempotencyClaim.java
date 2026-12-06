package com.isixs.paceon.api.running.idempotency;

public record RunEventIdempotencyClaim(
        boolean replay,
        int acceptedCount
) {
    public static RunEventIdempotencyClaim proceed(int acceptedCount) {
        return new RunEventIdempotencyClaim(false, acceptedCount);
    }

    public static RunEventIdempotencyClaim replay(int acceptedCount) {
        return new RunEventIdempotencyClaim(true, acceptedCount);
    }
}

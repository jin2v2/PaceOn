package com.isixs.paceon.worker.running;

import java.util.UUID;

/** Trusted backend lookup result. A Kafka sender cannot choose a URI or revision. */
public record RunInputReference(String runId, String userId, String sessionUuid,
                                long runSessionId, long summaryUserId, int inputRevision) {
    public RunInputReference {
        if (runId == null || runId.isBlank() || userId == null || userId.isBlank()
                || !UUID.fromString(sessionUuid).toString().equals(sessionUuid)
                || runSessionId < 1 || summaryUserId < 1 || summaryUserId > Integer.MAX_VALUE || inputRevision < 1) {
            throw new IllegalArgumentException("Invalid server input binding");
        }
    }

    public String commitPath() {
        return "commits/%s_r%010d.json".formatted(sessionUuid, inputRevision);
    }
}

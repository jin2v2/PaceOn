package com.isixs.paceon.worker.running.raw;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Trusted server binding. Kafka payloads cannot choose DB keys, chunks or model context. */
public record RawRunBinding(String runId, int userId, long runSessionId, int inputRevision,
                            String processedAt, List<String> chunkIds, JsonNode context) {
    public RawRunBinding {
        if (!UUID.fromString(runId).toString().equals(runId) || userId < 1 || runSessionId < 1
                || inputRevision < 1 || chunkIds == null || chunkIds.size() > 100_000
                || chunkIds.stream().anyMatch(id -> !UUID.fromString(id).toString().equals(id))
                || chunkIds.size() != chunkIds.stream().distinct().count()) {
            throw new IllegalArgumentException("Invalid trusted raw-run binding");
        }
        Instant.parse(processedAt);
        chunkIds = List.copyOf(chunkIds);
        context = context == null ? null : context.deepCopy();
    }
}

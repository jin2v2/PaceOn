package com.isixs.paceon.worker.running.raw;

import com.isixs.paceon.worker.running.WorkerJson;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

/** Proposed run.ended v2; the broker key must be the client run UUID. */
public record RawRunEndedEvent(String eventId, String runId, int userId, String endedAt,
                               int lastSequence, int totalSampleCount, String reason) {
    public RawRunEndedEvent {
        if (!UUID.fromString(eventId).toString().equals(eventId)
                || !UUID.fromString(runId).toString().equals(runId)
                || userId < 1 || lastSequence < 0 || totalSampleCount < 0
                || (totalSampleCount > 0 && lastSequence + 1 < totalSampleCount)
                || !("phone_ended".equals(reason) || "timeout".equals(reason))) {
            throw new IllegalArgumentException("Invalid run.ended v2 identity or counts");
        }
        Instant.parse(endedAt);
    }

    public static RawRunEndedEvent decode(byte[] value, byte[] key) throws IOException {
        if (value == null || value.length == 0 || value.length > 900_000) {
            throw new IllegalArgumentException("Invalid run.ended v2 size");
        }
        JsonNode node = WorkerJson.read(value);
        WorkerJson.fields(node, "event_id", "event_version", "run_id", "user_id", "ended_at",
                "last_sequence", "total_sample_count", "reason");
        if (WorkerJson.integer(node, "event_version", 2) != 2) {
            throw new IllegalArgumentException("Unsupported run.ended version");
        }
        var event = new RawRunEndedEvent(WorkerJson.text(node, "event_id"), WorkerJson.text(node, "run_id"),
                Math.toIntExact(WorkerJson.integer(node, "user_id", 1)), WorkerJson.text(node, "ended_at"),
                Math.toIntExact(WorkerJson.integer(node, "last_sequence", 0)),
                Math.toIntExact(WorkerJson.integer(node, "total_sample_count", 0)),
                WorkerJson.text(node, "reason"));
        if (!Arrays.equals(key, event.runId().getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("Kafka key must equal run_id");
        }
        return event;
    }
}

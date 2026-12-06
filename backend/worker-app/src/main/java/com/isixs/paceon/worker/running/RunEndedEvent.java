package com.isixs.paceon.worker.running;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

/** Provisional model four-field event. No final HTTP/Kafka schema is claimed. */
public record RunEndedEvent(String runId, String userId, long endedAt, String reason) {
    public RunEndedEvent {
        if (runId == null || runId.isBlank() || userId == null || userId.isBlank() || endedAt < 0
                || !("phone_ended".equals(reason) || "timeout".equals(reason))) {
            throw new IllegalArgumentException("Invalid run.ended fixture");
        }
    }

    public static RunEndedEvent decode(byte[] payload, byte[] key) throws IOException {
        if (payload == null || payload.length == 0 || payload.length > 900_000) {
            throw new IllegalArgumentException("Invalid run.ended size");
        }
        RunEndedEvent event = fromJson(WorkerJson.read(payload));
        if (!Arrays.equals(key, event.runId().getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("Kafka key must equal run_id");
        }
        return event;
    }

    public static RunEndedEvent fromJson(JsonNode node) {
        WorkerJson.fields(node, "run_id", "user_id", "ended_at", "reason");
        return new RunEndedEvent(WorkerJson.text(node, "run_id"), WorkerJson.text(node, "user_id"),
                WorkerJson.integer(node, "ended_at", 0), WorkerJson.text(node, "reason"));
    }

    public String fingerprint() throws IOException {
        return WorkerJson.sha256(WorkerJson.write(Map.of("run_id", runId, "user_id", userId,
                "ended_at", endedAt, "reason", reason)));
    }
}

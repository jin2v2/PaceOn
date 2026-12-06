package com.isixs.paceon.worker.results;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/** Draft v1 result contract. No HDFS reads, model execution or DB writes in this decoder. */
public record AnalysisCompletedEvent(JsonNode payload) {
    public static final int MAX_BYTES = 2_000_000;

    public AnalysisCompletedEvent {
        payload = payload.deepCopy();
        WorkerJson.fields(payload, "event_type", "event_version", "event_id", "trigger_event_id", "run_id",
                "run_session_id", "user_id", "input_revision", "context_revision", "state_version",
                "analysis_generation", "input_fingerprint", "algo_version", "config_hash", "processed_at",
                "capabilities", "result_row", "model_rows");
        String run = canonicalUuid(payload, "run_id");
        canonicalUuid(payload, "trigger_event_id");
        for (String field : new String[]{"run_session_id", "user_id", "input_revision", "context_revision",
                "state_version", "analysis_generation"}) { WorkerJson.integer(payload, field, 1); }
        if (WorkerJson.integer(payload, "user_id", 1) > Integer.MAX_VALUE
                || !"run.analysis.completed".equals(WorkerJson.text(payload, "event_type"))
                || WorkerJson.integer(payload, "event_version", 1) != 1) {
            throw new IllegalArgumentException("Invalid result event type/version/identity");
        }
        String identity = "run.analysis.completed:" + run + ":" + WorkerJson.integer(payload, "analysis_generation", 1);
        if (!UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString()
                .equals(canonicalUuid(payload, "event_id"))) {
            throw new IllegalArgumentException("Result event ID differs from run/generation");
        }
        String fingerprint = WorkerJson.text(payload, "input_fingerprint");
        String configHash = WorkerJson.text(payload, "config_hash");
        String algorithm = WorkerJson.text(payload, "algo_version");
        if (!fingerprint.matches("[0-9a-f]{64}") || !configHash.matches("[0-9a-f]{16}")) {
            throw new IllegalArgumentException("Invalid model provenance hash");
        }
        Instant processed = Instant.parse(WorkerJson.text(payload, "processed_at"));
        JsonNode row = payload.path("result_row");
        WorkerJson.fields(row, "run_session_id", "distance_m", "elapsed_s", "duration_s",
                "avg_pace_sec_per_km", "avg_hr_bpm", "report_json", "processed_at");
        if (WorkerJson.integer(row, "run_session_id", 1) != WorkerJson.integer(payload, "run_session_id", 1)
                || !processed.equals(Instant.parse(WorkerJson.text(row, "processed_at")))
                || !row.path("report_json").isObject()) {
            throw new IllegalArgumentException("Result row identity/time differs");
        }
        number(row, "distance_m", false);
        WorkerJson.integer(row, "elapsed_s", 0); WorkerJson.integer(row, "duration_s", 0);
        if (row.path("duration_s").longValue() > row.path("elapsed_s").longValue()) {
            throw new IllegalArgumentException("Active time exceeds elapsed time");
        }
        nullableInteger(row, "avg_pace_sec_per_km"); nullableInteger(row, "avg_hr_bpm");
        JsonNode caps = payload.path("capabilities");
        WorkerJson.fields(caps, "distance_pace", "heart_rate", "heart_rate_reason");
        String heart = WorkerJson.text(caps, "heart_rate");
        if (!"COMPLETED".equals(WorkerJson.text(caps, "distance_pace"))
                || !("COMPLETED".equals(heart) || "UNAVAILABLE".equals(heart))
                || ("UNAVAILABLE".equals(heart) && (!row.path("avg_hr_bpm").isNull()
                    || !caps.path("heart_rate_reason").isTextual()))
                || ("COMPLETED".equals(heart) && !caps.path("heart_rate_reason").isNull())) {
            throw new IllegalArgumentException("Invalid result capability");
        }
        JsonNode provenance = row.path("report_json").path("provenance");
        if (!algorithm.equals(WorkerJson.text(provenance, "algo_version"))
                || !fingerprint.equals(WorkerJson.text(provenance, "input_fingerprint"))
                || WorkerJson.integer(provenance, "input_revision", 1) != WorkerJson.integer(payload, "input_revision", 1)) {
            throw new IllegalArgumentException("Report provenance differs");
        }
        JsonNode rows = payload.path("model_rows");
        WorkerJson.fields(rows, "run_record", "segments_actual", "compliance", "condition", "metrics", "snapshots", "current", "report");
        for (String name : new String[]{"run_record", "condition", "metrics", "report"}) {
            runRow(rows.path(name), run, algorithm);
        }
        if (!rows.path("compliance").isNull()) { runRow(rows.path("compliance"), run, algorithm); }
        if (!rows.path("segments_actual").isArray() || !rows.path("snapshots").isArray()
                || rows.path("snapshots").isEmpty()) {
            throw new IllegalArgumentException("Invalid model row arrays");
        }
        rows.path("segments_actual").forEach(item -> runRow(item, run, algorithm));
        String user = Long.toString(WorkerJson.integer(payload, "user_id", 1));
        JsonNode current = rows.path("current");
        if (!user.equals(WorkerJson.text(current, "user_id")) || !current.path("state_json").isObject()) {
            throw new IllegalArgumentException("Current state user differs");
        }
        String snapshotId = canonicalUuid(current, "snapshot_id");
        boolean found = false;
        for (JsonNode snapshot : rows.path("snapshots")) {
            if (!user.equals(WorkerJson.text(snapshot, "user_id"))
                    || !run.equals(WorkerJson.text(snapshot, "source_run_id"))
                    || !algorithm.equals(WorkerJson.text(snapshot, "algo_version"))
                    || !configHash.equals(WorkerJson.text(snapshot, "config_hash"))) {
                throw new IllegalArgumentException("Snapshot provenance differs");
            }
            found |= snapshotId.equals(canonicalUuid(snapshot, "snapshot_id"));
        }
        if (!found) { throw new IllegalArgumentException("Current state points outside supplied snapshots"); }
    }

    @Override public JsonNode payload() { return payload.deepCopy(); }
    public String runId() { return payload.path("run_id").textValue(); }
    public String eventId() { return payload.path("event_id").textValue(); }
    public long generation() { return payload.path("analysis_generation").longValue(); }

    public static AnalysisCompletedEvent decode(byte[] body, byte[] key) throws IOException {
        if (body == null || body.length == 0 || body.length > MAX_BYTES) {
            throw new IllegalArgumentException("Invalid result size");
        }
        var event = new AnalysisCompletedEvent(WorkerJson.read(body));
        if (!java.util.Arrays.equals(key, event.runId().getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("Result Kafka key must match run_id");
        }
        return event;
    }

    private static String canonicalUuid(JsonNode node, String field) {
        String value = WorkerJson.text(node, field);
        if (!UUID.fromString(value).toString().equals(value)) { throw new IllegalArgumentException("Noncanonical UUID"); }
        return value;
    }
    private static void nullableInteger(JsonNode row, String field) {
        if (!row.path(field).isNull()) { WorkerJson.integer(row, field, 0); }
    }
    private static void number(JsonNode row, String field, boolean nullable) {
        JsonNode value = row.path(field);
        if (nullable && value.isNull()) { return; }
        if (!value.isNumber() || !Double.isFinite(value.doubleValue()) || value.doubleValue() < 0) {
            throw new IllegalArgumentException("Invalid nonnegative result number");
        }
    }
    private static void runRow(JsonNode row, String run, String algorithm) {
        if (!row.isObject() || !run.equals(WorkerJson.text(row, "run_id"))
                || !algorithm.equals(WorkerJson.text(row, "algo_version"))) {
            throw new IllegalArgumentException("Model row run/version differs");
        }
    }
}

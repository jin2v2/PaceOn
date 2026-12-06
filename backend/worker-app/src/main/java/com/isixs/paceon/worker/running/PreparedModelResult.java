package com.isixs.paceon.worker.running;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** Internal handoff candidate for existing running_model.pipeline output; no wire protocol is fixed. */
public record PreparedModelResult(String runId, String userId, int inputRevision, long generation,
                                   String inputSha256, String algoVersion, String configHash, JsonNode rows) {
    public static final List<String> TABLES = List.of("run_records", "run_segments_actual", "run_compliance",
            "run_condition", "run_metrics", "runner_state_snapshots", "runner_state_current", "run_reports");

    public PreparedModelResult {
        if (runId == null || runId.isBlank() || userId == null || userId.isBlank() || inputRevision < 1 || generation < 1
                || inputSha256 == null || !inputSha256.matches("[0-9a-f]{64}")
                || algoVersion == null || !algoVersion.matches("[0-9]{4}\\.[0-9]{2}\\.[0-9]{2}-[0-9]+")
                || configHash == null || !configHash.matches("[0-9a-f]{16}")) {
            throw new IllegalArgumentException("Model provenance required");
        }
        WorkerJson.fields(rows, TABLES.toArray(String[]::new));
        for (String table : TABLES) {
            if (!rows.get(table).isArray()) { throw new IllegalArgumentException("Expected model row array"); }
            for (JsonNode row : rows.get(table)) {
                if (!row.isObject()) { throw new IllegalArgumentException("Expected model row object"); }
            }
        }
        // These are invariant row shapes of process_run_full; optional compliance/segments may be empty.
        for (String table : List.of("run_records", "run_condition", "run_metrics", "run_reports")) {
            if (rows.get(table).size() != 1
                    || !runId.equals(WorkerJson.text(rows.get(table).get(0), "run_id"))
                    || !algoVersion.equals(WorkerJson.text(rows.get(table).get(0), "algo_version"))) {
                throw new IllegalArgumentException("Model row identity mismatch");
            }
        }
        if (rows.get("runner_state_current").size() != 1 || rows.get("runner_state_snapshots").isEmpty()) {
            throw new IllegalArgumentException("Model state rows required");
        }
        for (String table : List.of("run_compliance", "run_segments_actual")) {
            for (JsonNode row : rows.get(table)) {
                if (!runId.equals(WorkerJson.text(row, "run_id"))
                        || !algoVersion.equals(WorkerJson.text(row, "algo_version"))) {
                    throw new IllegalArgumentException("Model optional row identity mismatch");
                }
            }
        }
        for (JsonNode row : rows.get("runner_state_snapshots")) {
            if (!userId.equals(WorkerJson.text(row, "user_id"))
                    || !algoVersion.equals(WorkerJson.text(row, "algo_version"))
                    || !configHash.equals(WorkerJson.text(row, "config_hash"))) {
                throw new IllegalArgumentException("Model state provenance mismatch");
            }
        }
        if (!userId.equals(WorkerJson.text(rows.get("runner_state_current").get(0), "user_id"))) {
            throw new IllegalArgumentException("Model current owner mismatch");
        }
        rows = rows.deepCopy();
    }
}

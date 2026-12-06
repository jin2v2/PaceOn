package com.isixs.paceon.worker.running.raw;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.WorkerJson;
import com.isixs.paceon.worker.running.lake.LakeStore;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Reads only accepted chunk IDs from the trusted binding and verifies immutable commits. */
public final class HdfsRawRunInputSource implements RawRunWorker.InputSource {
    private final LakeStore store;

    public HdfsRawRunInputSource(LakeStore store) { this.store = store; }

    @Override
    public Optional<List<JsonNode>> load(RawRunBinding binding, RawRunEndedEvent ended) throws IOException {
        byte[] owner = store.read("owners/" + binding.runId() + ".json").orElse(null);
        if (owner == null) { return Optional.empty(); }
        JsonNode ownerJson = WorkerJson.read(owner);
        WorkerJson.fields(ownerJson, "run_id", "run_session_id", "user_id");
        if (!binding.runId().equals(WorkerJson.text(ownerJson, "run_id"))
                || WorkerJson.integer(ownerJson, "user_id", 1) != binding.userId()
                || WorkerJson.integer(ownerJson, "run_session_id", 1) != binding.runSessionId()) {
            throw new IllegalArgumentException("Raw owner binding differs");
        }

        List<JsonNode> batches = new ArrayList<>();
        Map<Integer, JsonNode> samples = new HashMap<>();
        for (String chunkId : binding.chunkIds()) {
            String commitPath = "commits/" + binding.runId() + "/" + chunkId + ".json";
            byte[] commit = store.read(commitPath).orElse(null);
            if (commit == null) { return Optional.empty(); }
            JsonNode manifest = WorkerJson.read(commit);
            WorkerJson.fields(manifest, "version", "run_id", "run_session_id", "user_id", "batch_id", "sequence_start", "sequence_end",
                    "sample_count", "object_path", "object_sha256");
            if (WorkerJson.integer(manifest, "version", 2) != 2
                    || !binding.runId().equals(WorkerJson.text(manifest, "run_id"))
                    || binding.userId() != WorkerJson.integer(manifest, "user_id", 1)
                    || binding.runSessionId() != WorkerJson.integer(manifest, "run_session_id", 1)
                    || !chunkId.equals(WorkerJson.text(manifest, "batch_id"))) {
                throw new IllegalArgumentException("Raw manifest identity differs");
            }
            String hash = WorkerJson.text(manifest, "object_sha256");
            if (!hash.matches("[0-9a-f]{64}")) { throw new IllegalArgumentException("Invalid raw checksum"); }
            String objectPath = "objects/" + binding.runId() + "/" + chunkId + "-" + hash + ".json";
            if (!objectPath.equals(WorkerJson.text(manifest, "object_path"))) {
                throw new IllegalArgumentException("Raw manifest object path differs");
            }
            byte[] bytes = store.read(objectPath).orElse(null);
            if (bytes == null) { return Optional.empty(); }
            if (!WorkerJson.sha256(bytes).equals(hash)) {
                throw new IllegalArgumentException("Raw object checksum differs");
            }
            JsonNode batch = WorkerJson.read(bytes);
            if (!binding.runId().equals(WorkerJson.text(batch, "run_id"))
                    || binding.userId() != WorkerJson.integer(batch, "user_id", 1)
                    || binding.runSessionId() != WorkerJson.integer(batch, "run_session_id", 1)
                    || !chunkId.equals(WorkerJson.text(batch, "batch_id"))) {
                throw new IllegalArgumentException("Raw object identity differs");
            }
            int from = Math.toIntExact(WorkerJson.integer(manifest, "sequence_start", 0));
            int to = Math.toIntExact(WorkerJson.integer(manifest, "sequence_end", 0));
            JsonNode raw = batch.path("raw_batch");
            JsonNode messages = raw.path("samples");
            if (!messages.isArray() || messages.size() != to - from + 1
                    || messages.size() != WorkerJson.integer(manifest, "sample_count", 1)
                    || from != WorkerJson.integer(batch, "sequence_start", 0)
                    || to != WorkerJson.integer(batch, "sequence_end", 0)
                    || from != WorkerJson.integer(raw, "sequenceStart", 0)
                    || to != WorkerJson.integer(raw, "sequenceEnd", 0)
                    || messages.size() != WorkerJson.integer(raw, "sampleCount", 1)
                    || messages.size() != WorkerJson.integer(batch, "sample_count", 1)
                    || !binding.runId().equals(WorkerJson.text(raw, "clientRunId"))
                    || !chunkId.equals(WorkerJson.text(raw, "batchId"))) {
                throw new IllegalArgumentException("Raw batch range differs from commit");
            }
            for (int index = 0; index < messages.size(); index++) {
                JsonNode message = messages.get(index);
                int sequence = Math.toIntExact(WorkerJson.integer(message, "seq", 0));
                if (sequence != from + index) {
                    throw new IllegalArgumentException("Raw batch sequence is not contiguous");
                }
                JsonNode previous = samples.putIfAbsent(sequence, message);
                if (previous != null && !previous.equals(message)) {
                    throw new IllegalArgumentException("Same sequence has conflicting raw values");
                }
            }
            batches.add(batch);
        }
        int count = ended.totalSampleCount();
        if (count == 0) { return Optional.empty(); }
        int first = ended.lastSequence() - count + 1;
        if (first < 0 || samples.size() > count) {
            throw new IllegalArgumentException("End metadata conflicts with committed raw range");
        }
        if (samples.keySet().stream().anyMatch(sequence -> sequence < first || sequence > ended.lastSequence())) {
            throw new IllegalArgumentException("Committed raw has sequence outside end range");
        }
        for (int offset = 0; offset < count; offset++) {
            int sequence = first + offset;
            if (!samples.containsKey(sequence)) { return Optional.empty(); }
        }
        if (samples.size() != count) {
            throw new IllegalArgumentException("Committed raw has sequence outside end range");
        }
        batches.sort(Comparator.comparingLong((JsonNode batch) -> batch.path("sequence_start").longValue())
                .thenComparingLong(batch -> batch.path("sequence_end").longValue())
                .thenComparing(batch -> batch.path("batch_id").textValue()));
        return Optional.of(List.copyOf(batches));
    }
}

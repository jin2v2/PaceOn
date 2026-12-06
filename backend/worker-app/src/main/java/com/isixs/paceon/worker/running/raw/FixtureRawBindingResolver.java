package com.isixs.paceon.worker.running.raw;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.util.Optional;

/** One-run local fixture; backend-owned DB lookup replaces this port. */
public final class FixtureRawBindingResolver implements RawRunWorker.BindingResolver {
    private final RawRunBinding binding;

    public FixtureRawBindingResolver(byte[] payload) throws IOException {
        JsonNode node = WorkerJson.read(payload);
        WorkerJson.fields(node, "run_id", "user_id", "run_session_id", "input_revision", "processed_at",
                "chunk_ids", "context");
        JsonNode chunks = node.path("chunk_ids");
        if (!chunks.isArray()) { throw new IllegalArgumentException("chunk_ids must be an array"); }
        binding = new RawRunBinding(WorkerJson.text(node, "run_id"),
                Math.toIntExact(WorkerJson.integer(node, "user_id", 1)),
                WorkerJson.integer(node, "run_session_id", 1),
                Math.toIntExact(WorkerJson.integer(node, "input_revision", 1)),
                WorkerJson.text(node, "processed_at"),
                chunks.valueStream().map(JsonNode::textValue).toList(), node.get("context"));
    }

    @Override
    public Optional<RawRunBinding> resolve(RawRunEndedEvent event) {
        return binding.runId().equals(event.runId()) && binding.userId() == event.userId()
                ? Optional.of(binding) : Optional.empty();
    }
}

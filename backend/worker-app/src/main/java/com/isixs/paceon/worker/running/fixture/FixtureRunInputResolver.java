package com.isixs.paceon.worker.running.fixture;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.RunEndedEvent;
import com.isixs.paceon.worker.running.RunInputReference;
import com.isixs.paceon.worker.running.RunInputResolver;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Local fixture only. Replace with authenticated persisted backend lookup. */
public final class FixtureRunInputResolver implements RunInputResolver {
    private final Map<RunEndedEvent, RunInputReference> references = new HashMap<>();

    public FixtureRunInputResolver(byte[] fixture) throws IOException {
        JsonNode entries = WorkerJson.read(fixture);
        if (entries == null || !entries.isArray()) { throw new IllegalArgumentException("Expected bindings array"); }
        for (JsonNode entry : entries) {
            WorkerJson.fields(entry, "event", "reference");
            RunEndedEvent event = RunEndedEvent.fromJson(entry.get("event"));
            JsonNode ref = entry.path("reference");
            WorkerJson.fields(ref, "run_id", "user_id", "session_uuid", "run_session_id", "summary_user_id", "input_revision");
            RunInputReference reference = new RunInputReference(WorkerJson.text(ref, "run_id"),
                    WorkerJson.text(ref, "user_id"), WorkerJson.text(ref, "session_uuid"),
                    WorkerJson.integer(ref, "run_session_id", 1), WorkerJson.integer(ref, "summary_user_id", 1),
                    Math.toIntExact(WorkerJson.integer(ref, "input_revision", 1)));
            if (!event.runId().equals(reference.runId()) || !event.userId().equals(reference.userId())
                    || references.putIfAbsent(event, reference) != null) {
                throw new IllegalArgumentException("Conflicting fixture binding");
            }
        }
    }

    @Override
    public Optional<RunInputReference> resolve(RunEndedEvent event) {
        return Optional.ofNullable(references.get(event));
    }
}

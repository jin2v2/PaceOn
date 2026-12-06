package com.isixs.paceon.worker.running;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.LoggerFactory;

/** Process-local operational counters, without user identifiers or health observations. */
public final class WorkerTelemetry {
    private final String instance = UUID.randomUUID().toString();
    private final Map<String, Long> counters = new LinkedHashMap<>();
    private final Consumer<String> writer;

    public WorkerTelemetry() {
        this(line -> LoggerFactory.getLogger("paceon.pipeline").info("{}", line));
    }

    public WorkerTelemetry(Consumer<String> writer) { this.writer = writer; }

    public synchronized void record(String event, Map<String, Object> details) {
        counters.merge(event, 1L, Long::sum);
        try {
            writer.accept(new String(WorkerJson.write(Map.of("kind", "pipeline_event", "component", "ended_worker",
                    "instance", instance, "at", Instant.now().toString(), "event", event,
                    "counters", new LinkedHashMap<>(counters), "details", details)), StandardCharsets.UTF_8));
        } catch (Exception ignored) { /* Diagnostics must not change offset or persistence decisions. */ }
    }
}

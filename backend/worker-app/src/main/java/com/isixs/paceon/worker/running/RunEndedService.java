package com.isixs.paceon.worker.running;

import java.io.IOException;
import java.util.Map;

public final class RunEndedService {
    private final RunInputResolver resolver;
    private final RunInputSource source;
    private final RunningModelClient model;
    private final RunResultSink sink;
    private final WorkerTelemetry telemetry;

    public RunEndedService(RunInputResolver resolver, RunInputSource source,
                           RunningModelClient model, RunResultSink sink) {
        this(resolver, source, model, sink, new WorkerTelemetry());
    }

    public RunEndedService(RunInputResolver resolver, RunInputSource source,
                           RunningModelClient model, RunResultSink sink, WorkerTelemetry telemetry) {
        this.resolver = resolver;
        this.source = source;
        this.model = model;
        this.sink = sink;
        this.telemetry = telemetry;
    }

    public PostgresDraft handle(RunEndedEvent event) throws IOException {
        long started = System.nanoTime();
        String phase = "input";
        try {
            CommittedRunInput input;
            try {
                RunInputReference ref = resolver.resolve(event)
                        .orElseThrow(() -> new RetryableInputException("RETRY_BINDING"));
                if (!ref.runId().equals(event.runId()) || !ref.userId().equals(event.userId())) {
                    throw new IllegalArgumentException("Event and trusted binding differ");
                }
                input = source.load(ref).orElseThrow(() -> new RetryableInputException("RETRY_INPUT"));
                if (!input.reference().equals(ref)) {
                    throw new IllegalArgumentException("Source returned a different input revision");
                }
            } catch (IOException e) {
                throw new RetryableInputException("RETRY_STORAGE", e);
            }
            phase = "model";
            RunAnalysis analysis = model.analyze(input);
            phase = "projection";
            PostgresDraft draft = PostgresDraft.from(input, analysis);
            phase = "staging";
            sink.stage(event, draft);
            telemetry.record("draft_staged", Map.of("analysis_status", draft.analysisStatus(),
                    "persistence_status", draft.persistenceStatus(), "elapsed_ms", (System.nanoTime() - started) / 1_000_000));
            return draft;
        } catch (IOException | RuntimeException exc) {
            telemetry.record("attempt_failed", Map.of("phase", phase, "error_type", exc.getClass().getSimpleName(),
                    "elapsed_ms", (System.nanoTime() - started) / 1_000_000));
            throw exc;
        }
    }
}

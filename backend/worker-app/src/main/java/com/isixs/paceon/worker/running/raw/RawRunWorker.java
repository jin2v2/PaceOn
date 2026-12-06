package com.isixs.paceon.worker.running.raw;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.RetryableInputException;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

/** Java controls trusted lookup, HDFS readiness, model call and durable staging. */
public final class RawRunWorker {
    public interface BindingResolver {
        Optional<RawRunBinding> resolve(RawRunEndedEvent event) throws IOException;
    }
    public interface InputSource {
        Optional<List<JsonNode>> load(RawRunBinding binding, RawRunEndedEvent event) throws IOException;
    }
    public interface ModelClient {
        JsonNode analyze(RawRunBinding binding, RawRunEndedEvent event, List<JsonNode> batches) throws IOException;
    }
    public interface ResultSink {
        void stage(RawRunBinding binding, JsonNode modelResponse) throws IOException;
    }

    private final BindingResolver resolver;
    private final InputSource source;
    private final ModelClient model;
    private final ResultSink sink;

    public RawRunWorker(BindingResolver resolver, InputSource source, ModelClient model, ResultSink sink) {
        this.resolver = resolver;
        this.source = source;
        this.model = model;
        this.sink = sink;
    }

    public JsonNode handle(RawRunEndedEvent event) throws IOException {
        RawRunBinding binding = resolver.resolve(event).orElseThrow(() -> new RetryableInputException("RETRY_BINDING"));
        if (!binding.runId().equals(event.runId()) || binding.userId() != event.userId()) {
            throw new IllegalArgumentException("Event and trusted binding differ");
        }
        List<JsonNode> batches = source.load(binding, event)
                .orElseThrow(() -> new RetryableInputException("RETRY_INPUT"));
        JsonNode response = model.analyze(binding, event, batches);
        if ("WAITING_CONTEXT".equals(response.path("analysis_status").asText())) {
            throw new RetryableInputException("RETRY_CONTEXT");
        }
        if (!"COMPLETED".equals(response.path("analysis_status").asText())) {
            throw new IllegalArgumentException("Incomplete raw model output cannot be staged as READY");
        }
        sink.stage(binding, response);
        return response;
    }
}

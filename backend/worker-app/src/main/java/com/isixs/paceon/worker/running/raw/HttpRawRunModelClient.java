package com.isixs.paceon.worker.running.raw;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.RetryableInputException;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Explicitly allow-listed Java -> Python raw analysis protocol v2. */
public final class HttpRawRunModelClient implements RawRunWorker.ModelClient {
    private final URI endpoint;
    private final Duration timeout;
    private final HttpClient client;

    public HttpRawRunModelClient(URI endpoint, Duration timeout, Set<String> allowedHosts, boolean requireHttps) {
        Set<String> hosts = allowedHosts.stream().map(value -> value.strip().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        String scheme = endpoint.getScheme() == null ? "" : endpoint.getScheme().toLowerCase(Locale.ROOT);
        String host = endpoint.getHost() == null ? "" : endpoint.getHost().toLowerCase(Locale.ROOT);
        if (!("http".equals(scheme) || "https".equals(scheme)) || (requireHttps && !"https".equals(scheme))
                || !hosts.contains(host) || endpoint.getUserInfo() != null || endpoint.getQuery() != null
                || endpoint.getFragment() != null || !"/internal/v2/raw-analysis".equals(endpoint.getPath())
                || timeout.toMillis() < 1 || timeout.toMillis() > 30_000) {
            throw new IllegalArgumentException("Raw model endpoint violates configured internal policy");
        }
        this.endpoint = endpoint;
        this.timeout = timeout;
        this.client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public JsonNode analyze(RawRunBinding binding, RawRunEndedEvent ended, List<JsonNode> batches) throws IOException {
        Map<String, Object> request = new HashMap<>();
        request.put("protocol_version", 2);
        request.put("input_kind", "RUN_RAW_V2");
        request.put("run_id", binding.runId());
        request.put("user_id", binding.userId());
        request.put("run_session_id", binding.runSessionId());
        request.put("input_revision", binding.inputRevision());
        request.put("processed_at", binding.processedAt());
        request.put("ended", Map.of("event_id", ended.eventId(), "event_version", 2,
                "run_id", ended.runId(), "user_id", ended.userId(), "ended_at", ended.endedAt(),
                "last_sequence", ended.lastSequence(), "total_sample_count", ended.totalSampleCount(),
                "reason", ended.reason()));
        request.put("batches", batches);
        request.put("context", binding.context());
        byte[] body = WorkerJson.write(request);
        if (body.length > 8_000_000) {
            throw new IllegalArgumentException("Raw model request exceeds transport limit");
        }
        HttpResponse<byte[]> response;
        try {
            response = client.send(HttpRequest.newBuilder(endpoint).timeout(timeout)
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException exc) {
            Thread.currentThread().interrupt();
            throw new RetryableInputException("RETRY_MODEL", exc);
        } catch (IOException exc) { throw new RetryableInputException("RETRY_MODEL", exc); }
        int status = response.statusCode();
        if (status == 408 || status == 429 || status >= 500) {
            throw new RetryableInputException("RETRY_MODEL");
        }
        if (status != 200 || response.body().length > 2_000_000) {
            throw new IllegalArgumentException("Raw model rejected request or response exceeded limit");
        }
        JsonNode result = WorkerJson.read(response.body());
        String analysis = WorkerJson.text(result, "analysis_status");
        if ("WAITING_CONTEXT".equals(analysis)) {
            WorkerJson.fields(result, "protocol_version", "input_kind", "request_sha256", "run_id", "user_id",
                    "run_session_id", "input_revision", "analysis_status", "reasons", "result_row");
            if (!result.path("result_row").isNull()) {
                throw new IllegalArgumentException("Waiting model response contains a result");
            }
        } else if ("COMPLETED".equals(analysis)) {
            WorkerJson.fields(result, "protocol_version", "input_kind", "request_sha256", "run_id", "user_id",
                    "run_session_id", "input_revision", "input_fingerprint", "analysis_status",
                    "capabilities", "result_row");
            JsonNode row = result.path("result_row");
            WorkerJson.fields(row, "run_session_id", "distance_m", "elapsed_s", "duration_s",
                    "avg_pace_sec_per_km", "avg_hr_bpm", "report_json", "processed_at");
            if (WorkerJson.integer(row, "run_session_id", 1) != binding.runSessionId()
                    || !binding.processedAt().equals(WorkerJson.text(row, "processed_at"))
                    || !result.path("input_fingerprint").asText().matches("[0-9a-f]{64}")
                    || !"COMPLETED".equals(result.path("capabilities").path("distance_pace").asText())
                    || ("UNAVAILABLE".equals(result.path("capabilities").path("heart_rate").asText())
                        && !row.path("avg_hr_bpm").isNull())) {
                throw new IllegalArgumentException("Raw model persistence projection differs");
            }
        } else {
            throw new IllegalArgumentException("Unsupported raw model analysis status");
        }
        if (WorkerJson.integer(result, "protocol_version", 2) != 2
                || !"RUN_RAW_V2".equals(WorkerJson.text(result, "input_kind"))
                || !WorkerJson.sha256(body).equals(WorkerJson.text(result, "request_sha256"))
                || !binding.runId().equals(WorkerJson.text(result, "run_id"))
                || binding.userId() != WorkerJson.integer(result, "user_id", 1)
                || binding.runSessionId() != WorkerJson.integer(result, "run_session_id", 1)
                || binding.inputRevision() != WorkerJson.integer(result, "input_revision", 1)) {
            throw new IllegalArgumentException("Raw model response identity/request mismatch");
        }
        return result;
    }
}

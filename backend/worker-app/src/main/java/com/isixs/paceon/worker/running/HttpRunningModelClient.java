package com.isixs.paceon.worker.running;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Explicitly allow-listed internal transport. No application upload API or DB access. */
public final class HttpRunningModelClient implements RunningModelClient {
    private final URI endpoint;
    private final Duration timeout;
    private final HttpClient client;

    public HttpRunningModelClient(URI endpoint, Duration timeout) {
        this(endpoint, timeout, Set.of("localhost", "127.0.0.1", "::1"), false);
    }

    public HttpRunningModelClient(URI endpoint, Duration timeout, Set<String> allowedHosts, boolean requireHttps) {
        Set<String> normalizedHosts = allowedHosts == null ? Set.of() : allowedHosts.stream()
                .map(host -> host.strip().toLowerCase(Locale.ROOT)).filter(host -> !host.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        String scheme = endpoint.getScheme() == null ? "" : endpoint.getScheme().toLowerCase(Locale.ROOT);
        String host = endpoint.getHost() == null ? "" : endpoint.getHost().toLowerCase(Locale.ROOT);
        if (!("http".equals(scheme) || "https".equals(scheme)) || (requireHttps && !"https".equals(scheme))
                || !normalizedHosts.contains(host)
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null
                || !"/internal/v1/summary-analysis".equals(endpoint.getPath())
                || timeout.toMillis() < 1 || timeout.toMillis() > 10_000) {
            throw new IllegalArgumentException("Model transport endpoint violates the configured internal policy");
        }
        this.endpoint = endpoint;
        this.timeout = timeout;
        this.client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override public RunAnalysis analyze(CommittedRunInput input) {
        byte[] body;
        try {
            if (input.payloadJson() == null
                    || !WorkerJson.sha256(input.payloadJson().getBytes(StandardCharsets.UTF_8)).equals(input.payloadSha256())
                    || !WorkerJson.read(input.payloadJson().getBytes(StandardCharsets.UTF_8)).equals(input.payload())) {
                throw new IllegalArgumentException("Original committed payload_json is required");
            }
            var ref = input.reference();
            body = WorkerJson.write(Map.of("protocol_version", 1, "input_kind", "APP_SUMMARY_V2",
                    "run_id", ref.runId(), "user_id", ref.userId(), "input_revision", ref.inputRevision(),
                    "session_uuid", ref.sessionUuid(), "run_session_id", ref.runSessionId(),
                    "summary_user_id", ref.summaryUserId(), "payload_sha256", input.payloadSha256(),
                    "payload_json", input.payloadJson()));
        } catch (IOException exc) { throw new IllegalArgumentException("Invalid model input", exc); }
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
        if (status == 408 || status == 429 || status >= 500) { throw new RetryableInputException("RETRY_MODEL"); }
        if (status != 200 || response.body().length > 64_000) {
            throw new IllegalArgumentException("Model rejected request or response exceeded limit");
        }
        try {
            JsonNode json = WorkerJson.read(response.body());
            WorkerJson.fields(json, "protocol_version", "input_kind", "request_sha256", "run_id", "user_id",
                    "input_revision", "payload_sha256", "status", "summary_version", "report");
            if (WorkerJson.integer(json, "protocol_version", 1) != 1
                    || !"APP_SUMMARY_V2".equals(WorkerJson.text(json, "input_kind"))
                    || !"SUMMARY_ONLY".equals(WorkerJson.text(json, "status"))
                    || !WorkerJson.sha256(body).equals(WorkerJson.text(json, "request_sha256"))) {
                throw new IllegalArgumentException("Model response contract/request mismatch");
            }
            var result = new SummaryModelResult(WorkerJson.text(json, "run_id"), WorkerJson.text(json, "user_id"),
                    Math.toIntExact(WorkerJson.integer(json, "input_revision", 1)),
                    WorkerJson.text(json, "payload_sha256"), WorkerJson.text(json, "summary_version"), json.get("report"));
            result.validateFor(input);
            return new RunAnalysis(RunAnalysis.Status.SUMMARY_ONLY, result.reasons(), null, result);
        } catch (IOException | ArithmeticException exc) { throw new IllegalArgumentException("Invalid model response", exc); }
    }
}

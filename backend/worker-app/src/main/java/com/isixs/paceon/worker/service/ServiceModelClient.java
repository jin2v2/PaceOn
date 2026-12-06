package com.isixs.paceon.worker.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Bounded HTTP client for the internal Python model service. */
public final class ServiceModelClient implements ServicePipeline.Model {
    private static final Set<String> LOOPBACK_HOSTS = Set.of("127.0.0.1", "localhost", "[::1]");
    static final Duration DEFAULT_ANALYSIS_TIMEOUT = Duration.ofSeconds(90);
    static final Duration MAX_ANALYSIS_TIMEOUT = Duration.ofMinutes(5);

    private final URI base;
    private final String authorization;
    private final Duration analysisTimeout;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public ServiceModelClient(URI base) {
        this(base, null, LOOPBACK_HOSTS, false, DEFAULT_ANALYSIS_TIMEOUT);
    }

    public ServiceModelClient(URI base, String token, Set<String> allowedHosts, boolean requireHttps) {
        this(base, token, allowedHosts, requireHttps, DEFAULT_ANALYSIS_TIMEOUT);
    }

    public ServiceModelClient(URI base, String token, Set<String> allowedHosts, boolean requireHttps,
                              Duration analysisTimeout) {
        String scheme = base.getScheme() == null ? "" : base.getScheme().toLowerCase(Locale.ROOT);
        String host = base.getHost() == null ? "" : base.getHost().toLowerCase(Locale.ROOT);
        Set<String> normalizedHosts = allowedHosts.stream()
                .map(value -> value.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        boolean loopback = LOOPBACK_HOSTS.contains(host);
        boolean validToken = token != null && token.length() >= 32 && token.chars().allMatch(value -> value < 128 && !Character.isWhitespace(value));

        if (!("http".equals(scheme) || "https".equals(scheme)) || (requireHttps && !"https".equals(scheme))
                || host.isEmpty() || !normalizedHosts.contains(host) || base.getUserInfo() != null
                || base.getQuery() != null || base.getFragment() != null
                || !(base.getPath().isEmpty() || "/".equals(base.getPath())) || base.getPort() == 0
                || (!loopback && !validToken) || (token != null && !validToken)) {
            throw new IllegalArgumentException("Invalid Python service origin or authentication configuration");
        }
        if (analysisTimeout == null || analysisTimeout.isZero() || analysisTimeout.isNegative()
                || analysisTimeout.compareTo(MAX_ANALYSIS_TIMEOUT) > 0) {
            throw new IllegalArgumentException("Model analysis timeout must be between 1ms and 5m");
        }
        this.base = base;
        this.authorization = token == null ? null : "Bearer " + token;
        this.analysisTimeout = analysisTimeout;
    }

    @Override public JsonNode info() throws IOException {
        return send(request("/internal/v3/model-info").GET().timeout(Duration.ofSeconds(5)).build(), 4096);
    }

    @Override public JsonNode analyze(JsonNode request) throws IOException {
        byte[] body = WorkerJson.write(request);
        if (body.length > ServiceInputs.MAX_BYTES) throw new IllegalArgumentException("Service request exceeds limit");
        JsonNode response = send(request("/internal/v3/service-analysis")
                .timeout(analysisTimeout).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(), ServiceInputs.MAX_BYTES);
        if (!WorkerJson.sha256(body).equals(response.path("request_sha256").asText())) {
            throw new IllegalArgumentException("Model response request checksum differs");
        }
        return response;
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(base.resolve(path));
        if (authorization != null) builder.header("Authorization", authorization);
        return builder;
    }

    private JsonNode send(HttpRequest request, int ceiling) throws IOException {
        try {
            var response = client.send(request, ignored -> new LimitedBody(ceiling));
            if (response.statusCode() != 200) throw new IOException("Model HTTP status " + response.statusCode());
            return WorkerJson.read(response.body());
        } catch (InterruptedException exc) {
            Thread.currentThread().interrupt();
            throw new IOException("Model call interrupted", exc);
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        LimitedBody(int limit) { this.limit = limit; }
        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription s) { subscription = s; s.request(1); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (output.size() + buffer.remaining() > limit) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("Model response exceeds limit"));
                    return;
                }
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                output.writeBytes(bytes);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable error) { result.completeExceptionally(error); }
        @Override public void onComplete() { result.complete(output.toByteArray()); }
    }
}

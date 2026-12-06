package com.isixs.paceon.worker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.isixs.paceon.worker.running.WorkerJson;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ServiceModelClientTest {
    private static final String TOKEN = "development-model-service-token-123456789";

    @Test void sendsBearerTokenWithoutPuttingItInTheOrigin() throws Exception {
        var authorization = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v3/model-info", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "{\"adapter_version\":\"a\",\"algo_version\":\"b\",\"config_hash\":\"c\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var client = new ServiceModelClient(origin, TOKEN, Set.of("127.0.0.1"), false);
            assertThat(client.info().path("config_hash").asText()).isEqualTo("c");
            assertThat(authorization).hasValue("Bearer " + TOKEN);
            assertThat(origin.toString()).doesNotContain(TOKEN);
        } finally {
            server.stop(0);
        }
    }

    @Test void remoteHttpRequiresAnExplicitHostTokenAndTransportDecision() {
        URI origin = URI.create("http://model.internal:8091");
        assertThatThrownBy(() -> new ServiceModelClient(origin, null, Set.of("model.internal"), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ServiceModelClient(origin, "short", Set.of("model.internal"), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ServiceModelClient(origin, TOKEN, Set.of("another.internal"), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ServiceModelClient(origin, TOKEN, Set.of("model.internal"), true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> new ServiceModelClient(origin, TOKEN, Set.of("model.internal"), false))
                .doesNotThrowAnyException();
    }

    @Test void configuredAnalysisTimeoutBoundsTheSlowModelCall() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v3/service-analysis", exchange -> {
            try { Thread.sleep(250); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        server.start();
        try {
            URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var client = new ServiceModelClient(origin, TOKEN, Set.of("127.0.0.1"), false,
                    Duration.ofMillis(50));
            assertThatThrownBy(() -> client.analyze(WorkerJson.read("{}".getBytes(StandardCharsets.UTF_8))))
                    .isInstanceOf(HttpTimeoutException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test void rejectsUnboundedAnalysisTimeouts() {
        URI origin = URI.create("http://127.0.0.1:8091");
        assertThatThrownBy(() -> new ServiceModelClient(origin, TOKEN, Set.of("127.0.0.1"), false,
                Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ServiceModelClient(origin, TOKEN, Set.of("127.0.0.1"), false,
                Duration.ofMinutes(6))).isInstanceOf(IllegalArgumentException.class);
    }
}

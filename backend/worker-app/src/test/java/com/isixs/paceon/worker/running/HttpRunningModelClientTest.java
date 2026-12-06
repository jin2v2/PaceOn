package com.isixs.paceon.worker.running;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.worker.running.fixture.FixtureRunInputResolver;
import com.isixs.paceon.worker.running.lake.HdfsRunInputSource;
import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.Acknowledgment;

class HttpRunningModelClientTest {
    HttpServer server;
    RunEndedEvent event;
    RunInputResolver resolver;
    RunInputSource source;
    CommittedRunInput input;
    @BeforeEach void setup() throws Exception {
        event = RunEndedEvent.fromJson(WorkerJson.read(Files.readAllBytes(Path.of("fixtures/run.ended.json"))));
        resolver = new FixtureRunInputResolver(Files.readAllBytes(Path.of("fixtures/run-bindings.json")));
        source = new HdfsRunInputSource(new LocalLakeStore(Path.of(getClass().getResource("/lake").toURI())));
        input = source.load(resolver.resolve(event).orElseThrow()).orElseThrow();
    }
    @AfterEach void close() { if (server != null) { server.stop(0); } }

    ObjectNode response(byte[] request) throws Exception {
        return (ObjectNode) WorkerJson.read(WorkerJson.write(Map.of(
                "protocol_version", 1, "input_kind", "APP_SUMMARY_V2", "request_sha256", WorkerJson.sha256(request),
                "run_id", input.reference().runId(), "user_id", input.reference().userId(),
                "input_revision", 2, "payload_sha256", input.payloadSha256(), "status", "SUMMARY_ONLY",
                "summary_version", "summary-v1", "report", Map.of(
                        "distance_m", 3020, "active_duration_s", 1122, "reported_avg_hr_bpm", 147.8,
                        "reported_avg_speed_mps", 2.65, "reported_avg_pace_sec_per_km", 378,
                        "pace_from_active_time_sec_per_km", 1122 / 3.02, "unavailable", SummaryModelResult.UNAVAILABLE))));
    }

    HttpRunningModelClient client(int failures, int failureStatus, Consumer<ObjectNode> mutate,
                                  AtomicInteger calls, Duration timeout, long delay) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/summary-analysis", exchange -> {
            try {
                byte[] request = exchange.getRequestBody().readAllBytes();
                ObjectNode result = response(request);
                mutate.accept(result);
                int status = calls.incrementAndGet() <= failures ? failureStatus : 200;
                if (delay > 0) { Thread.sleep(delay); }
                byte[] body = WorkerJson.write(result);
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            } catch (Exception ignored) { /* Timeout tests deliberately close the connection. */ }
            finally { exchange.close(); }
        });
        server.start();
        return new HttpRunningModelClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                + "/internal/v1/summary-analysis"), timeout);
    }

    ConsumerRecord<byte[], byte[]> record() throws Exception {
        return new ConsumerRecord<>("dev.model-test", 0, 0, event.runId().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                Files.readAllBytes(Path.of("fixtures/run.ended.json")));
    }

    @Test void modelFailureIsRetriedByContainerAsSeparateListenerDeliveries() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var model = client(1, 503, node -> {}, calls, Duration.ofSeconds(3), 0);
        RunResultSink sink = mock(RunResultSink.class);
        Acknowledgment ack = mock(Acknowledgment.class);
        var listener = new RunEndedListener(new RunEndedService(resolver, source, model, sink));
        assertThatThrownBy(() -> listener.onMessage(record(), ack)).isInstanceOf(RetryableInputException.class)
                .hasMessage("RETRY_MODEL");
        listener.onMessage(record(), ack);
        var captured = org.mockito.ArgumentCaptor.forClass(PostgresDraft.class);
        verify(sink).stage(eq(event), captured.capture());
        verify(ack).acknowledge();
        assertThat(calls).hasValue(2);
        assertThat(captured.getValue().analysisStatus()).isEqualTo("SUMMARY_ONLY");
        assertThat(captured.getValue().persistenceStatus()).isEqualTo("NOT_WRITTEN");
        assertThat(captured.getValue().modelRows()).isNull();
        assertThat(captured.getValue().summaryReport().get("reported_avg_pace_sec_per_km").doubleValue()).isEqualTo(378);
    }

    @Test void timeoutNeverWritesOrAcknowledges() throws Exception {
        var model = client(0, 200, node -> {}, new AtomicInteger(), Duration.ofMillis(50), 200);
        RunResultSink sink = mock(RunResultSink.class);
        Acknowledgment ack = mock(Acknowledgment.class);
        assertThatThrownBy(() -> new RunEndedListener(new RunEndedService(resolver, source, model, sink))
                .onMessage(record(), ack)).isInstanceOf(RetryableInputException.class).hasMessage("RETRY_MODEL");
        verifyNoInteractions(sink, ack);
    }

    @Test void rejectsOtherRequestsRevisionsAndCompletionClaims() throws Exception {
        for (Consumer<ObjectNode> mutate : java.util.List.<Consumer<ObjectNode>>of(
                n -> n.put("request_sha256", "0".repeat(64)), n -> n.put("input_revision", 3),
                n -> n.put("run_id", "another-run"), n -> n.put("user_id", "another-user"),
                n -> n.put("payload_sha256", "0".repeat(64)), n -> n.put("status", "COMPLETED"),
                n -> n.put("summary_version", "full-v1"),
                n -> ((ObjectNode) n.get("report")).put("runner_state_current", "READY"),
                n -> ((ObjectNode) n.get("report")).put("reported_avg_hr_bpm", 150),
                n -> ((ObjectNode) n.get("report")).put("pace_from_active_time_sec_per_km", 378))) {
            var model = client(0, 200, mutate, new AtomicInteger(), Duration.ofSeconds(3), 0);
            RunResultSink sink = mock(RunResultSink.class);
            Acknowledgment ack = mock(Acknowledgment.class);
            assertThatThrownBy(() -> new RunEndedListener(new RunEndedService(resolver, source, model, sink))
                    .onMessage(record(), ack)).isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(sink, ack);
            server.stop(0);
        }
    }

    @Test void rejectionIsNotRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var model = client(3, 400, node -> {}, calls, Duration.ofSeconds(3), 0);
        RunResultSink sink = mock(RunResultSink.class);
        Acknowledgment ack = mock(Acknowledgment.class);
        assertThatThrownBy(() -> new RunEndedListener(new RunEndedService(resolver, source, model, sink))
                .onMessage(record(), ack)).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(1);
        verifyNoInteractions(sink, ack);
    }

    @Test void endpointPolicyAllowsLocalhostAndExplicitContainerHost() {
        assertThatCode(() -> new HttpRunningModelClient(
                URI.create("http://localhost:8091/internal/v1/summary-analysis"), Duration.ofSeconds(1)))
                .doesNotThrowAnyException();
        assertThatCode(() -> new HttpRunningModelClient(
                URI.create("http://model-service:8091/internal/v1/summary-analysis"), Duration.ofSeconds(1),
                java.util.Set.of("model-service"), false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new HttpRunningModelClient(
                URI.create("http://model-service:8091/internal/v1/summary-analysis"), Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpRunningModelClient(
                URI.create("http://model-service:8091/internal/v1/summary-analysis"), Duration.ofSeconds(1),
                java.util.Set.of("model-service"), true)).isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> new HttpRunningModelClient(
                URI.create("https://model-service:8443/internal/v1/summary-analysis"), Duration.ofSeconds(1),
                java.util.Set.of("model-service"), true)).doesNotThrowAnyException();
    }
}

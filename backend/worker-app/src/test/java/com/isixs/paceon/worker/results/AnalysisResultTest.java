package com.isixs.paceon.worker.results;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.kafka.support.Acknowledgment;

class AnalysisResultTest {
    @TempDir Path root;

    static ObjectNode fixture() throws IOException {
        try (var stream = AnalysisResultTest.class.getResourceAsStream("/split/analysis-completed.json")) {
            return (ObjectNode) WorkerJson.read(stream.readAllBytes());
        }
    }
    static ConsumerRecord<byte[], byte[]> record(ObjectNode payload) throws IOException {
        var record = new ConsumerRecord<>("paceon.dev.run.analysis.completed", 0, 0,
                payload.path("run_id").asText().getBytes(StandardCharsets.UTF_8), WorkerJson.write(payload));
        record.headers().add("event_id", payload.path("event_id").asText().getBytes(StandardCharsets.UTF_8));
        record.headers().add("schema_version", new byte[]{'1'});
        return record;
    }

    @Test void acceptsActualPythonOutputAndReturnsDefensiveCopies() throws Exception {
        var payload = fixture();
        var event = new AnalysisCompletedEvent(payload);
        payload.put("user_id", 999);
        ((ObjectNode) event.payload()).put("user_id", 888);
        assertThat(event.payload().path("user_id").asInt()).isEqualTo(7);
        assertThat(event.payload().path("result_row").path("distance_m").asDouble()).isEqualTo(7.5);
    }

    @Test void rejectsWrongKeyVersionOwnerCapabilityAndProvenance() throws Exception {
        var payload = fixture();
        assertThatThrownBy(() -> AnalysisCompletedEvent.decode(WorkerJson.write(payload), new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
        for (String field : new String[]{"event_version", "run_session_id", "user_id", "analysis_generation"}) {
            var changed = fixture(); changed.put(field, 999);
            assertThatThrownBy(() -> new AnalysisCompletedEvent(changed)).isInstanceOf(IllegalArgumentException.class);
        }
        var capability = fixture(); ((ObjectNode) capability.path("capabilities")).put("distance_pace", "WAITING");
        assertThatThrownBy(() -> new AnalysisCompletedEvent(capability)).isInstanceOf(IllegalArgumentException.class);
        var provenance = fixture(); provenance.put("input_fingerprint", "a".repeat(64));
        assertThatThrownBy(() -> new AnalysisCompletedEvent(provenance)).isInstanceOf(IllegalArgumentException.class);
        var metric = fixture(); ((ObjectNode) metric.path("result_row")).put("distance_m", -1);
        assertThatThrownBy(() -> new AnalysisCompletedEvent(metric)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void sameGenerationIsIdempotentAndConflictingPayloadIsRejected() throws Exception {
        var sink = new LocalAnalysisResultSink(root);
        var event = new AnalysisCompletedEvent(fixture());
        assertThat(sink.accept(event)).isEqualTo(AnalysisResultSink.Outcome.STAGED);
        assertThat(sink.accept(event)).isEqualTo(AnalysisResultSink.Outcome.STAGED);
        var changed = fixture(); ((ObjectNode) changed.path("result_row")).put("distance_m", 8);
        assertThatThrownBy(() -> sink.accept(new AnalysisCompletedEvent(changed)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Conflicting");
        try (var paths = Files.list(root)) { assertThat(paths.count()).isEqualTo(1); }
    }

    @Test void outOfOrderGenerationsAreArchivedWithoutReplacingNewerOutput() throws Exception {
        var sink = new LocalAnalysisResultSink(root);
        var next = fixture(); next.put("analysis_generation", 2);
        next.put("event_id", UUID.nameUUIDFromBytes(("run.analysis.completed:"
                + next.path("run_id").asText() + ":2").getBytes(StandardCharsets.UTF_8)).toString());
        sink.accept(new AnalysisCompletedEvent(next));
        sink.accept(new AnalysisCompletedEvent(fixture()));
        try (var paths = Files.list(root)) { assertThat(paths.count()).isEqualTo(2); }
    }

    @Test void stagingFailureDoesNotAcknowledge() throws Exception {
        var ack = mock(Acknowledgment.class);
        var listener = new AnalysisResultListener(event -> { throw new IOException("disk full"); });
        assertThatThrownBy(() -> listener.receive(record(fixture()), ack)).isInstanceOf(IOException.class);
        verifyNoInteractions(ack);
    }

    @Test void duplicateValidResultsAckAfterStorageButBadHeadersDoNot() throws Exception {
        var ack = mock(Acknowledgment.class);
        var listener = new AnalysisResultListener(new LocalAnalysisResultSink(root));
        listener.receive(record(fixture()), ack);
        listener.receive(record(fixture()), ack);
        verify(ack, times(2)).acknowledge();
        var invalid = record(fixture()); invalid.headers().add("schema_version", new byte[]{'1'});
        assertThatThrownBy(() -> listener.receive(invalid, ack)).isInstanceOf(IllegalArgumentException.class);
        verifyNoMoreInteractions(ack);
    }

    @Test void rolesCannotBeCombined() {
        WorkerRoleGuard.verify(Set.of("result-worker-local"));
        for (String profile : new String[]{"raw-ended-worker-local", "raw-ended-worker-dev", "ended-worker-local", "ended-worker-dev"}) {
            assertThatThrownBy(() -> WorkerRoleGuard.verify(Set.of("result-worker-local", profile)))
                    .isInstanceOf(IllegalStateException.class);
        }
    }
}

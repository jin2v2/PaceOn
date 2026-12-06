package com.isixs.paceon.worker.running;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.isixs.paceon.worker.running.fixture.FixtureRunInputResolver;
import com.isixs.paceon.worker.running.fixture.LocalDraftSink;
import com.isixs.paceon.worker.running.lake.HdfsRunInputSource;
import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.kafka.support.Acknowledgment;

class RunEndedWorkerTest {
    @TempDir Path temporary;
    Path lake;
    RunEndedEvent event;
    RunInputReference reference;
    RunInputResolver resolver;
    HdfsRunInputSource source;
    LocalDraftSink sink;

    @BeforeEach
    void setup() throws Exception {
        lake = temporary.resolve("lake");
        Path fixture = Path.of(getClass().getResource("/lake").toURI());
        try (var paths = Files.walk(fixture)) {
            for (Path path : paths.toList()) {
                Path target = lake.resolve(fixture.relativize(path));
                if (Files.isDirectory(path)) { Files.createDirectories(target); }
                else { Files.copy(path, target); }
            }
        }
        event = RunEndedEvent.fromJson(WorkerJson.read(Files.readAllBytes(Path.of("fixtures/run.ended.json"))));
        resolver = new FixtureRunInputResolver(Files.readAllBytes(Path.of("fixtures/run-bindings.json")));
        reference = resolver.resolve(event).orElseThrow();
        source = new HdfsRunInputSource(new LocalLakeStore(lake));
        sink = new LocalDraftSink(temporary.resolve("drafts"));
    }

    private RunEndedService service(RunInputSource input, RunningModelClient model, RunResultSink output) {
        return new RunEndedService(resolver, input, model, output);
    }

    private ConsumerRecord<byte[], byte[]> record() throws IOException {
        return new ConsumerRecord<>("dev.run.ended.fixture", 0, 0, event.runId().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                Files.readAllBytes(Path.of("fixtures/run.ended.json")));
    }

    @Test
    void readsPythonParquetAndStagesUnsupportedSummary() throws Exception {
        PostgresDraft draft = service(source, new SummaryOnlyModelAdapter(), sink).handle(event);
        assertThat(draft.analysisStatus()).isEqualTo("INPUT_UNSUPPORTED");
        assertThat(draft.persistenceStatus()).isEqualTo("NOT_WRITTEN");
        assertThat(draft.observations()).containsEntry("distance_m", 3020.0)
                .containsEntry("active_duration_s", 1122L).containsEntry("avg_hr_bpm", 147.8)
                .containsEntry("avg_pace_sec_per_km", 378.0);
        assertThat(draft.provenance()).containsEntry("algo_version", null).containsEntry("input_revision", 2);
        assertThat(draft.reasons()).contains("heart_rate_timeseries_not_collected");
        assertThat(draft.observations()).doesNotContainKeys("is_valid", "moving_time_s", "max_bpm", "confirmed_at");
    }

    @Test
    void missingCommitNeverCallsModelOrAcknowledges() throws Exception {
        Files.delete(lake.resolve(reference.commitPath()));
        RunningModelClient model = mock(RunningModelClient.class);
        Acknowledgment ack = mock(Acknowledgment.class);
        RunEndedListener listener = new RunEndedListener(service(source, model, sink));
        assertThatThrownBy(() -> listener.onMessage(record(), ack)).isInstanceOf(RetryableInputException.class)
                .hasMessage("RETRY_INPUT");
        verifyNoInteractions(model, ack);
    }

    @Test
    void missingBindingHasDistinctRetryStatus() throws Exception {
        RunEndedService service = new RunEndedService(e -> Optional.empty(), source, new SummaryOnlyModelAdapter(), sink);
        assertThatThrownBy(() -> service.handle(event)).isInstanceOf(RetryableInputException.class).hasMessage("RETRY_BINDING");
    }

    @Test
    void olderRevisionDoesNotSubstituteForMissingRequestedRevision() throws Exception {
        Files.delete(lake.resolve(reference.commitPath()));
        assertThat(Files.exists(lake.resolve("commits/" + reference.sessionUuid() + "_r0000000001.json"))).isTrue();
        assertThat(source.load(reference)).isEmpty();
    }

    @Test
    void exactRevisionIsReadEvenWhenOtherRevisionsExist() throws Exception {
        RunInputReference older = new RunInputReference(reference.runId(), reference.userId(), reference.sessionUuid(),
                reference.runSessionId(), reference.summaryUserId(), 1);
        assertThat(source.load(older).orElseThrow().payload().at("/app_result/distanceMeters").doubleValue()).isEqualTo(3000.0);
        assertThat(source.load(reference).orElseThrow().payload().at("/app_result/distanceMeters").doubleValue()).isEqualTo(3020.0);
    }

    @Test
    void readsAllPythonV2FixturesIncludingMissingDatesAndAverages() throws Exception {
        try (var manifests = Files.list(lake.resolve("commits"))) {
            for (Path path : manifests.toList()) {
                var manifest = WorkerJson.read(Files.readAllBytes(path));
                String uuid = manifest.get("session_uuid").textValue();
                var owner = WorkerJson.read(Files.readAllBytes(lake.resolve("owners/uuid-" + uuid + ".json")));
                var ref = new RunInputReference("fixture-run", "fixture-user", uuid, owner.get("id").longValue(),
                        owner.get("user_id").longValue(), manifest.get("revision").intValue());
                assertThat(source.load(ref)).isPresent();
            }
        }
    }

    @Test
    void checksumCorruptionStopsWithoutAcknowledgment() throws Exception {
        var manifest = WorkerJson.read(Files.readAllBytes(lake.resolve(reference.commitPath())));
        Files.writeString(lake.resolve(manifest.get("parquet_path").textValue()), "corrupt");
        Acknowledgment ack = mock(Acknowledgment.class);
        assertThatThrownBy(() -> new RunEndedListener(service(source, new SummaryOnlyModelAdapter(), sink))
                .onMessage(record(), ack)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("checksum");
        verifyNoInteractions(ack);
    }

    @Test
    void missingParquetOrOwnerIsNotReady() throws Exception {
        Path owner = lake.resolve("owners/uuid-" + reference.sessionUuid() + ".json");
        byte[] ownerBytes = Files.readAllBytes(owner);
        Files.delete(owner);
        assertThat(source.load(reference)).isEmpty();
        Files.write(owner, ownerBytes);
        var manifest = WorkerJson.read(Files.readAllBytes(lake.resolve(reference.commitPath())));
        Files.delete(lake.resolve(manifest.get("parquet_path").textValue()));
        assertThat(source.load(reference)).isEmpty();
    }

    @Test
    void rejectsOwnerAndServerBindingMismatch() throws Exception {
        RunInputReference other = new RunInputReference(reference.runId(), reference.userId(), reference.sessionUuid(),
                reference.runSessionId(), reference.summaryUserId() + 1, reference.inputRevision());
        assertThatThrownBy(() -> source.load(other)).isInstanceOf(IllegalArgumentException.class);
        Files.writeString(lake.resolve("owners/id-" + reference.runSessionId() + ".json"), "{}");
        assertThatThrownBy(() -> source.load(reference)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void manifestCannotRedirectToAnotherObject() throws Exception {
        Path path = lake.resolve(reference.commitPath());
        ObjectNode manifest = (ObjectNode) WorkerJson.read(Files.readAllBytes(path));
        manifest.put("parquet_path", "../../other");
        Files.write(path, WorkerJson.write(manifest));
        assertThatThrownBy(() -> source.load(reference)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Manifest object path mismatch");
    }

    @Test
    void storageFailureIsDelegatedWithoutBlockingListenerRetry() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        RunInputSource delayed = ref -> {
            if (attempts.incrementAndGet() == 1) { throw new IOException("HDFS offline"); }
            return source.load(ref);
        };
        Acknowledgment ack = mock(Acknowledgment.class);
        assertThatThrownBy(() -> new RunEndedListener(service(delayed, new SummaryOnlyModelAdapter(), sink))
                .onMessage(record(), ack)).isInstanceOf(RetryableInputException.class).hasMessage("RETRY_STORAGE");
        assertThat(attempts.get()).isEqualTo(1);
        verifyNoInteractions(ack);
    }

    @Test
    void outputFailureNeverAcknowledges() throws Exception {
        RunResultSink failed = (e, d) -> { throw new IOException("disk full"); };
        Acknowledgment ack = mock(Acknowledgment.class);
        assertThatThrownBy(() -> new RunEndedListener(service(source, new SummaryOnlyModelAdapter(), failed))
                .onMessage(record(), ack)).isInstanceOf(IOException.class);
        verifyNoInteractions(ack);
    }

    @Test
    void replayAfterRestartProducesOneIdenticalDraft() throws Exception {
        service(source, new SummaryOnlyModelAdapter(), sink).handle(event);
        Path draftPath = temporary.resolve("drafts").resolve(event.fingerprint() + ".json");
        byte[] first = Files.readAllBytes(draftPath);
        service(source, new SummaryOnlyModelAdapter(), new LocalDraftSink(temporary.resolve("drafts"))).handle(event);
        assertThat(Files.readAllBytes(draftPath)).isEqualTo(first);
        try (var files = Files.list(temporary.resolve("drafts"))) { assertThat(files.count()).isEqualTo(1); }
    }

    @Test
    void changedInputCannotOverwriteDraftForSameEvent() throws Exception {
        service(source, new SummaryOnlyModelAdapter(), sink).handle(event);
        RunInputReference older = new RunInputReference(reference.runId(), reference.userId(), reference.sessionUuid(),
                reference.runSessionId(), reference.summaryUserId(), 1);
        PostgresDraft different = PostgresDraft.from(source.load(older).orElseThrow(),
                new SummaryOnlyModelAdapter().analyze(source.load(older).orElseThrow()));
        assertThatThrownBy(() -> sink.stage(event, different)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preservesNullableObservationsWithoutInventingFallbacks() throws Exception {
        CommittedRunInput original = source.load(reference).orElseThrow();
        ObjectNode payload = original.payload().deepCopy();
        ObjectNode app = (ObjectNode) payload.get("app_result");
        app.putNull("averageHeartRateBpm");
        app.putNull("averagePaceMillisPerKilometer");
        app.put("distanceMeters", 3000.125);
        ((ObjectNode) payload.get("session")).putNull("started_at");
        CommittedRunInput input = new CommittedRunInput(reference, payload, original.payloadSha256());
        PostgresDraft draft = PostgresDraft.from(input, new SummaryOnlyModelAdapter().analyze(input));
        assertThat(draft.observations()).containsEntry("avg_hr_bpm", null).containsEntry("avg_pace_sec_per_km", null)
                .containsEntry("started_at", null).containsEntry("distance_m", 3000.125);
    }

    @Test
    void delayedRequestedRevisionRetriesWithoutUsingOlderRevisionAndReportsWait() throws Exception {
        Path commit = lake.resolve(reference.commitPath());
        byte[] committed = Files.readAllBytes(commit);
        Files.delete(commit);
        var logs = new java.util.ArrayList<String>();
        WorkerTelemetry telemetry = new WorkerTelemetry(logs::add);
        AtomicInteger reads = new AtomicInteger();
        RunInputSource delayed = ref -> {
            var loaded = source.load(ref);
            if (reads.incrementAndGet() == 1) {
                assertThat(loaded).isEmpty();
                Files.write(commit, committed);
            }
            return loaded;
        };
        RunningModelClient model = spy(new SummaryOnlyModelAdapter());
        var service = new RunEndedService(resolver, delayed, model, sink, telemetry);
        Acknowledgment ack = mock(Acknowledgment.class);
        assertThatThrownBy(() -> new RunEndedListener(service, telemetry).onMessage(record(), ack))
                .isInstanceOf(RetryableInputException.class).hasMessage("RETRY_INPUT");
        new RunEndedListener(service, telemetry).onMessage(record(), ack);
        verify(model).analyze(argThat(input -> input.reference().inputRevision() == 2));
        verify(ack).acknowledge();
        String output = String.join("\n", logs);
        assertThat(output).contains("attempt_failed", "delivery_failed", "draft_staged", "acknowledged");
        assertThat(output).doesNotContain(reference.sessionUuid(), "averageHeartRateBpm", "distanceMeters");
    }

    @Test
    void lostAcknowledgmentAfterStagingReplaysOneDraftAfterRestart() throws Exception {
        var logs = new java.util.ArrayList<String>();
        var telemetry = new WorkerTelemetry(logs::add);
        Acknowledgment failedAck = mock(Acknowledgment.class);
        doThrow(new IllegalStateException("Broker unavailable")).when(failedAck).acknowledge();
        var service = new RunEndedService(resolver, source, new SummaryOnlyModelAdapter(), sink, telemetry);
        assertThatThrownBy(() -> new RunEndedListener(service, telemetry).onMessage(record(), failedAck))
                .isInstanceOf(RetryableInputException.class).hasMessage("RETRY_ACK");
        assertThat(String.join("\n", logs)).contains("delivery_failed", "\"phase\":\"ack\"");
        Acknowledgment recoveredAck = mock(Acknowledgment.class);
        var restarted = new RunEndedService(resolver, source, new SummaryOnlyModelAdapter(),
                new LocalDraftSink(temporary.resolve("drafts")), telemetry);
        new RunEndedListener(restarted, telemetry).onMessage(record(), recoveredAck);
        verify(recoveredAck).acknowledge();
        try (var files = Files.list(temporary.resolve("drafts"))) { assertThat(files.count()).isEqualTo(1); }
    }

    @Test
    void modelFailureIsCountedSeparatelyAndBrokenTelemetryCannotBlockSuccess() throws Exception {
        var logs = new java.util.ArrayList<String>();
        var telemetry = new WorkerTelemetry(logs::add);
        RunningModelClient failed = input -> { throw new RetryableInputException("RETRY_MODEL"); };
        Acknowledgment ack = mock(Acknowledgment.class);
        var service = new RunEndedService(resolver, source, failed, sink, telemetry);
        assertThatThrownBy(() -> new RunEndedListener(service, telemetry).onMessage(record(), ack))
                .isInstanceOf(RetryableInputException.class);
        verifyNoInteractions(ack);
        assertThat(String.join("\n", logs)).contains("\"phase\":\"model\"", "attempt_failed", "delivery_failed");
        var broken = new WorkerTelemetry(line -> { throw new IllegalStateException("log unavailable"); });
        var recovered = new RunEndedService(resolver, source, new SummaryOnlyModelAdapter(), sink, broken);
        new RunEndedListener(recovered, broken).onMessage(record(), ack);
        verify(ack).acknowledge();
    }

    @Test
    void invalidWireAndKeyAreRejectedBeforeProcessing() throws Exception {
        byte[] original = record().value();
        assertThatThrownBy(() -> RunEndedEvent.decode(original, null)).isInstanceOf(IllegalArgumentException.class);
        for (String payload : new String[]{"null", "{\"run_id\":\"x\",\"run_id\":\"y\"}",
                new String(original, java.nio.charset.StandardCharsets.UTF_8).replace("1789255860000", "1.5"),
                new String(original, java.nio.charset.StandardCharsets.UTF_8).replace("1789255860000", "true")}) {
            assertThatThrownBy(() -> RunEndedEvent.decode(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8), record().key()))
                    .isInstanceOfAny(IllegalArgumentException.class, IOException.class);
        }
    }
}

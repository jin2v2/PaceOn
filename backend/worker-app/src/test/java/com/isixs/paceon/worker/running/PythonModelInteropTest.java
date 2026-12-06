package com.isixs.paceon.worker.running;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.isixs.paceon.worker.running.fixture.FixtureRunInputResolver;
import com.isixs.paceon.worker.running.fixture.LocalDraftSink;
import com.isixs.paceon.worker.running.lake.HdfsRunInputSource;
import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.kafka.support.Acknowledgment;

@EnabledIfEnvironmentVariable(named = "PACEON_TEST_PYTHON", matches = ".+")
class PythonModelInteropTest {
    @TempDir Path temporary;

    @Test void realPythonModelHttpCallFromJavaListenerStagesOnceAfterReplay() throws Exception {
        Path repo = Path.of("../..").toAbsolutePath().normalize();
        Path ready = temporary.resolve("ready.json");
        var builder = new ProcessBuilder(System.getenv("PACEON_TEST_PYTHON"), "-m", "paceon_model_service.server", "--port", "0");
        builder.environment().put("PYTHONPATH", String.join(java.io.File.pathSeparator,
                repo.resolve("data/model-service").toString(), repo.resolve("data/pipeline-common").toString(),
                repo.resolve("data/running-model/src").toString()));
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        builder.redirectOutput(ready.toFile()).redirectError(temporary.resolve("stderr.log").toFile());
        Process process = builder.start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (process.isAlive() && Files.size(ready) == 0 && System.nanoTime() < deadline) { Thread.sleep(25); }
            assertThat(process.isAlive()).withFailMessage(Files.readString(temporary.resolve("stderr.log"))).isTrue();
            int port = WorkerJson.read(Files.readAllBytes(ready)).get("port").intValue();
            var model = new HttpRunningModelClient(URI.create("http://127.0.0.1:" + port + "/internal/v1/summary-analysis"),
                    Duration.ofSeconds(5));
            byte[] eventBytes = Files.readAllBytes(Path.of("fixtures/run.ended.json"));
            RunEndedEvent event = RunEndedEvent.fromJson(WorkerJson.read(eventBytes));
            var resolver = new FixtureRunInputResolver(Files.readAllBytes(Path.of("fixtures/run-bindings.json")));
            var source = new HdfsRunInputSource(new LocalLakeStore(Path.of(getClass().getResource("/lake").toURI())));
            Path drafts = temporary.resolve("drafts");
            var service = new RunEndedService(resolver, source, model, new LocalDraftSink(drafts));
            var record = new ConsumerRecord<>("dev.python-model", 0, 0,
                    event.runId().getBytes(java.nio.charset.StandardCharsets.UTF_8), eventBytes);
            Acknowledgment ack = mock(Acknowledgment.class);
            new RunEndedListener(service).onMessage(record, ack);
            // Fresh sink/client instances model a process restart and deterministic replay.
            var restarted = new RunEndedService(resolver, source,
                    new HttpRunningModelClient(URI.create("http://127.0.0.1:" + port + "/internal/v1/summary-analysis"),
                            Duration.ofSeconds(5)), new LocalDraftSink(drafts));
            new RunEndedListener(restarted).onMessage(record, ack);
            verify(ack, times(2)).acknowledge();
            try (var files = Files.list(drafts)) {
                var all = files.toList();
                assertThat(all).hasSize(1);
                var draft = WorkerJson.read(Files.readAllBytes(all.get(0)));
                assertThat(draft.get("analysisStatus").textValue()).isEqualTo("SUMMARY_ONLY");
                assertThat(draft.get("persistenceStatus").textValue()).isEqualTo("NOT_WRITTEN");
                assertThat(draft.get("summaryReport").get("pace_from_active_time_sec_per_km").doubleValue())
                        .isCloseTo(1122 / 3.02, within(1e-9));
                assertThat(draft.get("modelRows").isNull()).isTrue();
                Files.createDirectories(Path.of("build/model-interop"));
                Files.write(Path.of("build/model-interop/summary-draft.json"), Files.readAllBytes(all.get(0)));
            }
        } finally {
            process.destroy();
            if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); }
        }
    }
}

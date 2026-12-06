package com.isixs.paceon.worker.running.raw;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.worker.running.RetryableInputException;
import com.isixs.paceon.worker.running.WorkerJson;
import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.kafka.support.Acknowledgment;

@EnabledIfEnvironmentVariable(named = "PACEON_TEST_PYTHON", matches = ".+")
class RawRunInteropTest {
    @TempDir Path temporary;

    @Test void kafkaFixtureHdfsCommitJavaPythonModelAndDurableStagingReplay() throws Exception {
        Path repo = Path.of("../..").toAbsolutePath().normalize();
        String python = System.getenv("PACEON_TEST_PYTHON");
        String paths = String.join(java.io.File.pathSeparator, repo.resolve("data/model-service").toString(),
                repo.resolve("data/pipeline-common").toString(), repo.resolve("data/running-model/src").toString(),
                repo.resolve("data/hadoop").toString());
        Path exported = temporary.resolve("exported");
        var export = new ProcessBuilder(python, "-m", "paceon_model_service.fixture_export", exported.toString());
        export.environment().put("PYTHONPATH", paths);
        export.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        export.redirectError(temporary.resolve("export-stderr.log").toFile());
        Process exporter = export.start();
        assertThat(exporter.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(exporter.exitValue()).withFailMessage(Files.readString(temporary.resolve("export-stderr.log")))
                .isZero();

        Path ready = temporary.resolve("ready.json");
        var launch = new ProcessBuilder(python, "-m", "paceon_model_service.server", "--port", "0");
        launch.environment().put("PYTHONPATH", paths);
        launch.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        launch.redirectOutput(ready.toFile()).redirectError(temporary.resolve("server-stderr.log").toFile());
        Process server = launch.start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (server.isAlive() && Files.size(ready) == 0 && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            assertThat(server.isAlive()).withFailMessage(Files.readString(temporary.resolve("server-stderr.log")))
                    .isTrue();
            int port = WorkerJson.read(Files.readAllBytes(ready)).get("port").intValue();
            JsonNode bindingJson = WorkerJson.read(Files.readAllBytes(exported.resolve("binding.json")));
            RawRunBinding binding = new RawRunBinding(bindingJson.get("run_id").textValue(),
                    bindingJson.get("user_id").intValue(), bindingJson.get("run_session_id").longValue(),
                    bindingJson.get("input_revision").intValue(), bindingJson.get("processed_at").textValue(),
                    bindingJson.get("chunk_ids").valueStream().map(JsonNode::textValue).toList(),
                    bindingJson.get("context"));
            byte[] endedBytes = Files.readAllBytes(exported.resolve("run.ended.json"));
            var record = new ConsumerRecord<>("dev.raw-ended", 0, 0,
                    binding.runId().getBytes(StandardCharsets.UTF_8), endedBytes);
            Path drafts = temporary.resolve("drafts");
            var source = new HdfsRawRunInputSource(new LocalLakeStore(exported.resolve("lake")));
            var model = new HttpRawRunModelClient(
                    URI.create("http://127.0.0.1:" + port + "/internal/v2/raw-analysis"),
                    Duration.ofSeconds(5), Set.of("127.0.0.1"), false);
            var resolver = (RawRunWorker.BindingResolver) event -> java.util.Optional.of(binding);
            var worker = new RawRunWorker(resolver, source, model, new LocalRawResultSink(drafts));
            Acknowledgment ack = mock(Acknowledgment.class);
            new RawRunEndedListener(worker).onMessage(record, ack);
            new RawRunEndedListener(worker).onMessage(record, ack);
            verify(ack, times(2)).acknowledge();
            try (var files = Files.list(drafts)) {
                var all = files.toList();
                assertThat(all).hasSize(1);
                JsonNode staged = WorkerJson.read(Files.readAllBytes(all.get(0)));
                assertThat(staged.get("analysis_status").textValue()).isEqualTo("COMPLETED");
                assertThat(staged.get("result_row").get("run_session_id").longValue()).isEqualTo(42);
                assertThat(staged.get("result_row").get("distance_m").doubleValue()).isEqualTo(7.5);
            }

            Path commit = exported.resolve("lake/commits").resolve(binding.runId())
                    .resolve(binding.chunkIds().get(0) + ".json");
            Files.delete(commit);
            Acknowledgment pendingAck = mock(Acknowledgment.class);
            assertThatThrownBy(() -> new RawRunEndedListener(worker).onMessage(record, pendingAck))
                    .isInstanceOf(RetryableInputException.class).hasMessage("RETRY_INPUT");
            verifyNoInteractions(pendingAck);
        } finally {
            server.destroy();
            if (!server.waitFor(5, TimeUnit.SECONDS)) { server.destroyForcibly(); }
        }
    }
}

package com.isixs.paceon.worker.results;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfEnvironmentVariable(named = "PACEON_TEST_PYTHON", matches = ".+")
@SpringBootTest(properties = {"result-worker.topic=paceon.dev.run.analysis.completed",
        "result-worker.group=paceon-dev-results-interop"})
@ActiveProfiles("result-worker-local")
@EmbeddedKafka(partitions = 1, topics = {"paceon.dev.run.ended", "paceon.dev.run.reprocess", "paceon.dev.run.analysis.completed"},
        bootstrapServersProperty = "result-worker.bootstrap-servers")
@DirtiesContext
class SplitWorkerKafkaTest {
    private static final Path ROOT = Path.of("build/split-kafka-test/" + java.util.UUID.randomUUID()).toAbsolutePath();
    @Autowired EmbeddedKafkaBroker broker;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry properties) {
        properties.add("result-worker.staging-root", () -> ROOT.resolve("java-results").toString());
    }

    private ProcessBuilder python(String... arguments) throws IOException {
        Files.createDirectories(ROOT);
        var command = new java.util.ArrayList<String>();
        command.add(System.getenv("PACEON_TEST_PYTHON"));
        command.addAll(java.util.List.of(arguments));
        var builder = new ProcessBuilder(command);
        Path repo = Path.of("../..").toAbsolutePath().normalize();
        builder.environment().put("PYTHONPATH", String.join(java.io.File.pathSeparator,
                java.util.stream.Stream.of("analysis-worker", "model-service", "pipeline-common", "hadoop", "running-model/src")
                        .map(path -> repo.resolve("data").resolve(path).toString()).toList()));
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        return builder;
    }

    @Test void backendTriggerThroughPythonModelKafkaAndJavaStorageWithReplay() throws Exception {
        Path exported = ROOT.resolve("fixture");
        Path exportLog = ROOT.resolve("export.log");
        var exporter = python("-m", "paceon_analysis.fixture", exported.toString())
                .redirectErrorStream(true).redirectOutput(exportLog.toFile()).start();
        try {
            assertThat(exporter.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(exporter.exitValue()).withFailMessage(Files.readString(exportLog)).isZero();
        } finally { if (exporter.isAlive()) { exporter.destroyForcibly().waitFor(5, TimeUnit.SECONDS); } }

        Path log = ROOT.resolve("worker.log");
        var process = python("-m", "paceon_analysis.cli", "consume", "--bindings", exported.resolve("bindings.json").toString(),
                "--state-dir", ROOT.resolve("python-state").toString(), "--local-lake", exported.resolve("lake").toString(),
                "--bootstrap", broker.getBrokersAsString(), "--group", "paceon-dev-analysis-interop")
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try (var producer = new KafkaProducer<byte[], byte[]>(Map.of("bootstrap.servers", broker.getBrokersAsString(),
                    "key.serializer", ByteArraySerializer.class, "value.serializer", ByteArraySerializer.class));
             var admin = AdminClient.create(Map.of("bootstrap.servers", broker.getBrokersAsString()))) {
            var signal = WorkerJson.read(Files.readAllBytes(exported.resolve("trigger.json")));
            byte[] key = signal.path("payload").path("run_id").asText().getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < 2; i++) {
                var record = new ProducerRecord<>("paceon.dev.run.ended", key, WorkerJson.write(signal.path("payload")));
                record.headers().add("event_id", signal.path("event_id").asText().getBytes(StandardCharsets.UTF_8));
                record.headers().add("schema_version", new byte[]{'1'});
                record.headers().add("trace_id", "interop".getBytes(StandardCharsets.UTF_8));
                producer.send(record).get(10, TimeUnit.SECONDS);
            }
            await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
                assertThat(process.isAlive()).withFailMessage(Files.readString(log)).isTrue();
                assertThat(committed(admin, "paceon-dev-analysis-interop", "paceon.dev.run.ended")).isEqualTo(2);
                assertThat(committed(admin, "paceon-dev-results-interop", "paceon.dev.run.analysis.completed")).isEqualTo(1);
            });
            try (var paths = Files.list(ROOT.resolve("java-results"))) {
                var results = paths.toList();
                assertThat(results).hasSize(1);
                var event = new AnalysisCompletedEvent(WorkerJson.read(Files.readAllBytes(results.get(0))));
                assertThat(event.payload().path("result_row").path("distance_m").asDouble()).isEqualTo(7.5);
                assertThat(event.payload().path("model_rows").path("current").path("user_id").asText()).isEqualTo("7");
            }
        } finally {
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS)) { process.destroyForcibly().waitFor(5, TimeUnit.SECONDS); }
        }
    }

    private long committed(AdminClient admin, String group, String topic) throws Exception {
        var offsets = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get(5, TimeUnit.SECONDS);
        var offset = offsets.get(new TopicPartition(topic, 0));
        return offset == null ? -1 : offset.offset();
    }
}

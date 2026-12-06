package com.isixs.paceon.worker.running;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(properties = {"ended-worker.topic=dev.run.ended.java-test",
        "ended-worker.group=paceon-ended-local-java-test", "ended-worker.retry-attempts=2",
        "ended-worker.retry-delay-ms=0", "ended-worker.input-retry-delay-ms=1000",
        "ended-worker.bindings=file:fixtures/run-bindings.json"})
@ActiveProfiles("ended-worker-local")
@EmbeddedKafka(partitions = 1, topics = "dev.run.ended.java-test",
        bootstrapServersProperty = "ended-worker.bootstrap-servers")
@DirtiesContext
class EndedWorkerKafkaTest {
    private static final String TOPIC = "dev.run.ended.java-test";
    private static final String GROUP = "paceon-ended-local-java-test";
    private static final Path ROOT = createRoot();
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired KafkaListenerEndpointRegistry registry;

    private static Path createRoot() {
        try {
            Path root = Path.of("build/kafka-test/" + java.util.UUID.randomUUID()).toAbsolutePath();
            Files.createDirectories(root.resolve("lake"));
            return root;
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("ended-worker.local-lake", () -> ROOT.resolve("lake").toString());
        properties.add("ended-worker.draft-root", () -> ROOT.resolve("drafts").toString());
        properties.add("ended-worker.quarantine-root", () -> ROOT.resolve("quarantine").toString());
    }

    @Test
    void springListenerPausesPendingPartitionResumesAndQuarantinesInvalidRecord() throws Exception {
        byte[] body = Files.readAllBytes(Path.of("fixtures/run.ended.json"));
        byte[] key = "fixture-run-201".getBytes(StandardCharsets.UTF_8);
        var container = registry.getListenerContainer("ended-local");
        try (var producer = new KafkaProducer<byte[], byte[]>(Map.of("bootstrap.servers", broker.getBrokersAsString(),
                "key.serializer", ByteArraySerializer.class, "value.serializer", ByteArraySerializer.class));
             var admin = AdminClient.create(Map.of("bootstrap.servers", broker.getBrokersAsString()))) {
            producer.send(new ProducerRecord<>(TOPIC, key, body)).get(10, TimeUnit.SECONDS);
            var partition = new TopicPartition(TOPIC, 0);
            await().atMost(Duration.ofSeconds(10)).until(() -> container.getContainerFor(TOPIC, 0) != null);
            var partitionContainer = container.getContainerFor(TOPIC, 0);
            await().atMost(Duration.ofSeconds(30)).until(() -> partitionContainer.isPartitionPaused(partition)
                    || partitionContainer.isPartitionPauseRequested(partition));
            assertThat(container.isRunning()).isTrue();
            assertThat(committed(admin)).isLessThan(1);
            try (var paths = Files.list(ROOT.resolve("drafts"))) { assertThat(paths.count()).isZero(); }

            Path fixture = Path.of(getClass().getResource("/lake").toURI());
            try (var paths = Files.walk(fixture)) {
                for (Path path : paths.toList()) {
                    Path target = ROOT.resolve("lake").resolve(fixture.relativize(path));
                    if (Files.isDirectory(path)) { Files.createDirectories(target); }
                    else { Files.copy(path, target); }
                }
            }
            await().atMost(Duration.ofSeconds(30)).until(() -> committed(admin) == 1);
            await().atMost(Duration.ofSeconds(10)).until(() -> !partitionContainer.isPartitionPaused(partition)
                    && !partitionContainer.isPartitionPauseRequested(partition));
            producer.send(new ProducerRecord<>(TOPIC, key, body)).get(10, TimeUnit.SECONDS);
            await().atMost(Duration.ofSeconds(20)).until(() -> committed(admin) == 2);
            try (var paths = Files.list(ROOT.resolve("drafts"))) {
                var drafts = paths.toList();
                assertThat(drafts).hasSize(1);
                var result = WorkerJson.read(Files.readAllBytes(drafts.get(0)));
                assertThat(result.get("analysisStatus").textValue()).isEqualTo("INPUT_UNSUPPORTED");
                assertThat(result.get("persistenceStatus").textValue()).isEqualTo("NOT_WRITTEN");
            }
            producer.send(new ProducerRecord<>(TOPIC, "wrong-key".getBytes(StandardCharsets.UTF_8), body)).get(10, TimeUnit.SECONDS);
            producer.send(new ProducerRecord<>(TOPIC, key, body)).get(10, TimeUnit.SECONDS);
            await().atMost(Duration.ofSeconds(20)).until(() -> committed(admin) == 4);
            assertThat(container.isRunning()).isTrue();
            try (var paths = Files.list(ROOT.resolve("quarantine"))) {
                var quarantined = paths.toList();
                assertThat(quarantined).hasSize(1);
                var envelope = WorkerJson.read(Files.readAllBytes(quarantined.get(0)));
                assertThat(envelope.get("reason").textValue()).isEqualTo("INVALID_EVENT");
                assertThat(envelope.get("offset").longValue()).isEqualTo(2);
            }
        }
    }

    private long committed(AdminClient admin) throws Exception {
        var offsets = admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata().get(5, TimeUnit.SECONDS);
        var offset = offsets.get(new TopicPartition(TOPIC, 0));
        return offset == null ? -1 : offset.offset();
    }
}

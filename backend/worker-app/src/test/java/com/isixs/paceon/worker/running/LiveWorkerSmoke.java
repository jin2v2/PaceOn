package com.isixs.paceon.worker.running;

import com.isixs.paceon.worker.running.fixture.FixtureRunInputResolver;
import com.isixs.paceon.worker.running.fixture.LocalDraftSink;
import com.isixs.paceon.worker.running.fixture.LocalRunEventQuarantine;
import com.isixs.paceon.worker.running.lake.HdfsRunInputSource;
import com.isixs.paceon.worker.running.lake.WebHdfsStore;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.kafka.listener.AcknowledgingMessageListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/** Explicit integration entry point, not a discovered test or production application. */
public final class LiveWorkerSmoke {
    public static void main(String[] args) throws Exception {
        if (args.length != 4) { throw new IllegalArgumentException("bootstrap webhdfs existing-v2-root output-dir"); }
        String suffix = UUID.randomUUID().toString();
        String topic = "dev.run.ended.java-smoke." + suffix;
        String group = "paceon-ended-local-" + suffix;
        Path output = Path.of(args[3]).resolve(suffix);
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("smoke", Map.of(
                "ended-worker.bootstrap-servers", args[0], "ended-worker.topic", topic, "ended-worker.group", group,
                "ended-worker.input-retry-delay-ms", "500", "ended-worker.retry-delay-ms", "100")));
        var configuration = new EndedWorkerConfiguration();
        var scheduler = configuration.endedWorkerRetryScheduler();
        scheduler.initialize();
        var pauseService = configuration.endedWorkerPauseService(new KafkaListenerEndpointRegistry(), scheduler);
        var telemetry = new WorkerTelemetry();
        var quarantine = new LocalRunEventQuarantine(output.resolve("quarantine"));
        var factory = configuration.endedKafkaListenerContainerFactory(environment, pauseService, quarantine,
                telemetry, configuration.endedWorkerLocalNaming());
        var container = factory.createContainer(topic);
        container.getContainerProperties().setGroupId(group);
        var ready = new HdfsRunInputSource(new WebHdfsStore(URI.create(args[1]), args[2], "hadoop"));
        var missing = new HdfsRunInputSource(new WebHdfsStore(URI.create(args[1]), args[2] + "/missing-" + suffix, "hadoop"));
        AtomicReference<RunInputSource> source = new AtomicReference<>(missing);
        var resolver = new FixtureRunInputResolver(Files.readAllBytes(Path.of("fixtures/run-bindings.json")));
        var service = new RunEndedService(resolver, ref -> source.get().load(ref),
                new SummaryOnlyModelAdapter(), new LocalDraftSink(output.resolve("drafts")));
        var listener = new RunEndedListener(service);
        container.getContainerProperties().setMessageListener((AcknowledgingMessageListener<byte[], byte[]>) (record, ack) -> {
            try { listener.onMessage(record, ack); }
            catch (Exception e) { throw new IllegalStateException("Smoke listener failure", e); }
        });
        byte[] body = Files.readAllBytes(Path.of("fixtures/run.ended.json"));
        byte[] key = "fixture-run-201".getBytes(StandardCharsets.UTF_8);
        try (var admin = AdminClient.create(Map.of("bootstrap.servers", args[0]));
             var producer = new KafkaProducer<byte[], byte[]>(Map.of("bootstrap.servers", args[0],
                     "key.serializer", ByteArraySerializer.class, "value.serializer", ByteArraySerializer.class))) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(15, TimeUnit.SECONDS);
            container.start();
            producer.send(new ProducerRecord<>(topic, key, body)).get(15, TimeUnit.SECONDS);
            var partition = new TopicPartition(topic, 0);
            until(() -> {
                var owner = container.getContainerFor(topic, 0);
                return owner != null && (owner.isPartitionPaused(partition) || owner.isPartitionPauseRequested(partition));
            });
            check(container.isRunning(), "Missing input stopped the container");
            check(committed(admin, group, topic) < 1, "Missing input offset was committed");
            System.out.println("Verified: missing HDFS input pauses its partition without commit");
            source.set(ready);
            until(() -> committed(admin, group, topic) == 1);
            until(() -> {
                var owner = container.getContainerFor(topic, 0);
                return owner != null && !owner.isPartitionPaused(partition) && !owner.isPartitionPauseRequested(partition);
            });
            producer.send(new ProducerRecord<>(topic, key, body)).get(15, TimeUnit.SECONDS);
            until(() -> committed(admin, group, topic) == 2);
            try (var files = Files.list(output.resolve("drafts"))) {
                var drafts = files.toList();
                check(drafts.size() == 1, "Expected one idempotent draft");
                check(WorkerJson.read(Files.readAllBytes(drafts.get(0))).get("analysisStatus").textValue()
                        .equals("INPUT_UNSUPPORTED"), "Summary completed model analysis");
            }
            producer.send(new ProducerRecord<>(topic, "wrong-key".getBytes(StandardCharsets.UTF_8), body)).get(15, TimeUnit.SECONDS);
            producer.send(new ProducerRecord<>(topic, key, body)).get(15, TimeUnit.SECONDS);
            until(() -> committed(admin, group, topic) == 4);
            check(container.isRunning(), "Invalid event stopped the container");
            try (var files = Files.list(output.resolve("quarantine"))) {
                check(files.count() == 1, "Expected one quarantined invalid event");
            }
            byte[] evidence = WorkerJson.write(Map.of("status", "passed", "topic", topic, "group", group,
                    "hdfs_root", args[2], "missing_input_uncommitted", true, "partition_resumed", true,
                    "duplicate_drafts", 1, "invalid_event_quarantined", true, "postgres_written", false));
            Files.write(output.resolve("evidence.json"), evidence);
            System.out.println(new String(evidence, StandardCharsets.UTF_8));
        } finally {
            container.stop();
            scheduler.shutdown();
        }
    }

    private static long committed(AdminClient admin, String group, String topic) throws Exception {
        var offset = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get(5, TimeUnit.SECONDS)
                .get(new TopicPartition(topic, 0));
        return offset == null ? -1 : offset.offset();
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }

    private interface Check { boolean ready() throws Exception; }

    private static void until(Check check) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            if (check.ready()) { return; }
            Thread.sleep(100);
        }
        throw new AssertionError("Live worker verification timed out");
    }
}

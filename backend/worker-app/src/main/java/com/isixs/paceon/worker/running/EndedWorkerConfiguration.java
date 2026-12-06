package com.isixs.paceon.worker.running;

import com.isixs.paceon.worker.running.fixture.FixtureRunInputResolver;
import com.isixs.paceon.worker.running.fixture.LocalDraftSink;
import com.isixs.paceon.worker.running.fixture.LocalRunEventQuarantine;
import com.isixs.paceon.worker.running.lake.HdfsRunInputSource;
import com.isixs.paceon.worker.running.lake.LakeStore;
import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import com.isixs.paceon.worker.running.lake.WebHdfsStore;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerContainerPauseService;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
@EnableKafka
@Profile({"ended-worker-local", "ended-worker-dev"})
public class EndedWorkerConfiguration {
    @Bean
    WorkerTelemetry workerTelemetry() { return new WorkerTelemetry(); }

    @Bean("endedWorkerNaming")
    @Profile("ended-worker-local")
    WorkerNaming endedWorkerLocalNaming() { return new WorkerNaming("dev.", "paceon-ended-local-"); }

    @Bean("endedWorkerNaming")
    @Profile("ended-worker-dev")
    WorkerNaming endedWorkerDevNaming() { return new WorkerNaming("paceon.dev.", "paceon-dev-ended-"); }

    @Bean
    RunInputResolver runInputResolver(Environment env, ResourceLoader loader) throws IOException {
        try (var input = loader.getResource(env.getRequiredProperty("ended-worker.bindings")).getInputStream()) {
            return new FixtureRunInputResolver(input.readAllBytes());
        }
    }

    @Bean
    RunInputSource runInputSource(Environment env) throws IOException {
        String local = env.getProperty("ended-worker.local-lake");
        String web = env.getProperty("ended-worker.webhdfs-url");
        if ((local == null) == (web == null)) {
            throw new IllegalArgumentException("Choose exactly one local-lake or webhdfs-url");
        }
        LakeStore store = local != null ? new LocalLakeStore(Path.of(local))
                : new WebHdfsStore(URI.create(web), env.getRequiredProperty("ended-worker.hdfs-root"),
                env.getProperty("ended-worker.hdfs-user", "hadoop"));
        return new HdfsRunInputSource(store);
    }

    @Bean
    RunResultSink runResultSink(Environment env) throws IOException {
        return new LocalDraftSink(Path.of(env.getRequiredProperty("ended-worker.draft-root")));
    }

    @Bean
    RunEventQuarantine runEventQuarantine(Environment env) throws IOException {
        return new LocalRunEventQuarantine(Path.of(env.getProperty("ended-worker.quarantine-root",
                "worker-app/build/quarantine")));
    }

    @Bean
    RunningModelClient runningModelClient(Environment env) {
        String url = env.getProperty("ended-worker.model-url");
        if (url == null) { return new SummaryOnlyModelAdapter(); }
        Set<String> allowedHosts = Arrays.stream(env.getProperty("ended-worker.model-allowed-hosts",
                        "localhost,127.0.0.1,::1").split(","))
                .map(String::strip).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
        return new HttpRunningModelClient(URI.create(url),
                Duration.ofMillis(env.getProperty("ended-worker.model-timeout-ms", Long.class, 5000L)),
                allowedHosts, env.getProperty("ended-worker.model-require-https", Boolean.class, false));
    }

    @Bean
    RunEndedService runEndedService(RunInputResolver resolver, RunInputSource source,
                                   RunningModelClient model, RunResultSink sink, WorkerTelemetry telemetry) {
        return new RunEndedService(resolver, source, model, sink, telemetry);
    }

    @Bean
    RunEndedListener runEndedListener(RunEndedService service, WorkerTelemetry telemetry) {
        return new RunEndedListener(service, telemetry);
    }

    @Bean(destroyMethod = "shutdown")
    ThreadPoolTaskScheduler endedWorkerRetryScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("ended-worker-retry-");
        return scheduler;
    }

    @Bean
    ListenerContainerPauseService endedWorkerPauseService(KafkaListenerEndpointRegistry registry,
                                                           ThreadPoolTaskScheduler endedWorkerRetryScheduler) {
        return new ListenerContainerPauseService(registry, endedWorkerRetryScheduler);
    }

    @Bean
    ConcurrentKafkaListenerContainerFactory<byte[], byte[]> endedKafkaListenerContainerFactory(
            Environment env, ListenerContainerPauseService pauseService,
            RunEventQuarantine quarantine, WorkerTelemetry telemetry, WorkerNaming endedWorkerNaming) {
        endedWorkerNaming.verify(env.getRequiredProperty("ended-worker.topic"),
                env.getRequiredProperty("ended-worker.group"));
        var consumerFactory = new DefaultKafkaConsumerFactory<byte[], byte[]>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, env.getRequiredProperty("ended-worker.bootstrap-servers"),
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 1,
                ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, 300_000,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class));
        var factory = new ConcurrentKafkaListenerContainerFactory<byte[], byte[]>();
        factory.setConsumerFactory(consumerFactory);
        factory.setConcurrency(1);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        factory.getContainerProperties().setSyncCommits(true);
        factory.getContainerProperties().setPauseImmediate(true);
        factory.getContainerProperties().setPollTimeoutWhilePaused(Duration.ofMillis(100));
        factory.setCommonErrorHandler(errorHandler(env, pauseService, quarantine, telemetry));
        return factory;
    }

    DefaultErrorHandler errorHandler(Environment env, ListenerContainerPauseService pauseService,
                                     RunEventQuarantine quarantine, WorkerTelemetry telemetry) {
        int attempts = env.getProperty("ended-worker.retry-attempts", Integer.class, 3);
        long inputDelay = env.getProperty("ended-worker.input-retry-delay-ms", Long.class, 5000L);
        long transientDelay = env.getProperty("ended-worker.retry-delay-ms", Long.class, 1000L);
        if (attempts < 1 || attempts > 10 || inputDelay < 1 || inputDelay > 300_000
                || transientDelay < 0 || transientDelay > 300_000) {
            throw new IllegalArgumentException("Invalid ended-worker retry policy");
        }
        var handler = new PartitionPausingErrorHandler((record, failure) -> quarantine.quarantine(record, failure),
                new FixedBackOff(transientDelay, attempts - 1L), pauseService);
        handler.defaultFalse();
        handler.addRetryableExceptions(RetryableInputException.class, IOException.class);
        handler.setBackOffFunction((record, failure) -> switch (EndedWorkerFailurePolicy.classify(failure)) {
            case INPUT_PENDING -> new FixedBackOff(inputDelay, FixedBackOff.UNLIMITED_ATTEMPTS);
            case TRANSIENT -> new FixedBackOff(transientDelay, attempts - 1L);
            case INVALID -> new FixedBackOff(0, 0);
        });
        handler.setCommitRecovered(true);
        handler.setAckAfterHandle(false);
        handler.setRetryListeners(new RetryListener() {
            @Override public void failedDelivery(org.apache.kafka.clients.consumer.ConsumerRecord<?, ?> record,
                                                 Exception failure, int deliveryAttempt) {
                telemetry.record("retry_scheduled", Map.of("reason", EndedWorkerFailurePolicy.reason(failure),
                        "attempt", deliveryAttempt, "topic", record.topic(), "partition", record.partition(),
                        "offset", record.offset()));
            }
            @Override public void recovered(org.apache.kafka.clients.consumer.ConsumerRecord<?, ?> record,
                                            Exception failure) {
                telemetry.record("quarantined", Map.of("reason", EndedWorkerFailurePolicy.reason(failure),
                        "topic", record.topic(), "partition", record.partition(), "offset", record.offset()));
            }
            @Override public void recoveryFailed(org.apache.kafka.clients.consumer.ConsumerRecord<?, ?> record,
                                                 Exception original, Exception failure) {
                telemetry.record("quarantine_failed", Map.of("reason", EndedWorkerFailurePolicy.reason(original),
                        "error_type", failure.getClass().getSimpleName(), "topic", record.topic(),
                        "partition", record.partition(), "offset", record.offset()));
            }
        });
        return handler;
    }
}

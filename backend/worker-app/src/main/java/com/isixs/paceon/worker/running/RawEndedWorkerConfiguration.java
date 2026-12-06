package com.isixs.paceon.worker.running;

import com.isixs.paceon.worker.running.fixture.LocalRunEventQuarantine;
import com.isixs.paceon.worker.running.lake.LakeStore;
import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import com.isixs.paceon.worker.running.lake.WebHdfsStore;
import com.isixs.paceon.worker.running.raw.FixtureRawBindingResolver;
import com.isixs.paceon.worker.running.raw.HdfsRawRunInputSource;
import com.isixs.paceon.worker.running.raw.HttpRawRunModelClient;
import com.isixs.paceon.worker.running.raw.LocalRawResultSink;
import com.isixs.paceon.worker.running.raw.RawRunEndedListener;
import com.isixs.paceon.worker.running.raw.RawRunWorker;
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
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerContainerPauseService;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.FixedBackOff;

/** Fixture-backed v2 profiles. Production binding/DB transaction belongs to backend integration. */
@Configuration(proxyBeanMethods = false)
@EnableKafka
@Profile({"raw-ended-worker-local", "raw-ended-worker-dev"})
public class RawEndedWorkerConfiguration {
    @Bean("rawEndedWorkerNaming")
    @Profile("raw-ended-worker-local")
    WorkerNaming rawEndedWorkerLocalNaming() { return new WorkerNaming("dev.", "paceon-raw-ended-local-"); }

    @Bean("rawEndedWorkerNaming")
    @Profile("raw-ended-worker-dev")
    WorkerNaming rawEndedWorkerDevNaming() { return new WorkerNaming("paceon.dev.", "paceon-dev-raw-ended-"); }

    @Bean
    RawRunWorker.BindingResolver rawRunBindingResolver(Environment env, ResourceLoader loader) throws IOException {
        try (var input = loader.getResource(env.getRequiredProperty("raw-ended-worker.bindings")).getInputStream()) {
            return new FixtureRawBindingResolver(input.readAllBytes());
        }
    }

    @Bean
    RawRunWorker.InputSource rawRunInputSource(Environment env) throws IOException {
        String local = env.getProperty("raw-ended-worker.local-lake");
        String web = env.getProperty("raw-ended-worker.webhdfs-url");
        if ((local == null) == (web == null)) {
            throw new IllegalArgumentException("Choose exactly one local-lake or webhdfs-url");
        }
        LakeStore store = local != null ? new LocalLakeStore(Path.of(local))
                : new WebHdfsStore(URI.create(web), env.getProperty("raw-ended-worker.hdfs-root", "/paceon/raw-v2"),
                        env.getProperty("raw-ended-worker.hdfs-user", "hadoop"));
        return new HdfsRawRunInputSource(store);
    }

    @Bean
    RawRunWorker.ModelClient rawRunModelClient(Environment env) {
        Set<String> hosts = Arrays.stream(env.getProperty("raw-ended-worker.model-allowed-hosts",
                        "localhost,127.0.0.1,::1").split(","))
                .map(String::strip).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
        return new HttpRawRunModelClient(URI.create(env.getRequiredProperty("raw-ended-worker.model-url")),
                Duration.ofMillis(env.getProperty("raw-ended-worker.model-timeout-ms", Long.class, 5000L)),
                hosts, env.getProperty("raw-ended-worker.model-require-https", Boolean.class, false));
    }

    @Bean
    RawRunWorker.ResultSink rawRunResultSink(Environment env) throws IOException {
        return new LocalRawResultSink(Path.of(env.getRequiredProperty("raw-ended-worker.draft-root")));
    }

    @Bean
    RawRunWorker rawRunWorker(RawRunWorker.BindingResolver resolver, RawRunWorker.InputSource source,
                              RawRunWorker.ModelClient model, RawRunWorker.ResultSink sink) {
        return new RawRunWorker(resolver, source, model, sink);
    }

    @Bean
    RawRunEndedListener rawRunEndedListener(RawRunWorker worker) { return new RawRunEndedListener(worker); }

    @Bean
    RunEventQuarantine rawRunEventQuarantine(Environment env) throws IOException {
        return new LocalRunEventQuarantine(Path.of(env.getProperty("raw-ended-worker.quarantine-root",
                "worker-app/build/raw-quarantine")));
    }

    @Bean(destroyMethod = "shutdown")
    ThreadPoolTaskScheduler rawEndedRetryScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("raw-ended-retry-");
        return scheduler;
    }

    @Bean
    ListenerContainerPauseService rawEndedPauseService(KafkaListenerEndpointRegistry registry,
                                                       ThreadPoolTaskScheduler rawEndedRetryScheduler) {
        return new ListenerContainerPauseService(registry, rawEndedRetryScheduler);
    }

    @Bean
    ConcurrentKafkaListenerContainerFactory<byte[], byte[]> rawEndedKafkaListenerContainerFactory(
            Environment env, ListenerContainerPauseService rawEndedPauseService,
            RunEventQuarantine rawRunEventQuarantine, WorkerNaming rawEndedWorkerNaming) {
        rawEndedWorkerNaming.verify(env.getRequiredProperty("raw-ended-worker.topic"),
                env.getRequiredProperty("raw-ended-worker.group"));
        var consumerFactory = new DefaultKafkaConsumerFactory<byte[], byte[]>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, env.getRequiredProperty("raw-ended-worker.bootstrap-servers"),
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 1,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class));
        var factory = new ConcurrentKafkaListenerContainerFactory<byte[], byte[]>();
        factory.setConsumerFactory(consumerFactory);
        factory.setConcurrency(1);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        factory.getContainerProperties().setSyncCommits(true);
        factory.getContainerProperties().setPauseImmediate(true);
        factory.setCommonErrorHandler(rawErrorHandler(env, rawEndedPauseService, rawRunEventQuarantine));
        return factory;
    }

    DefaultErrorHandler rawErrorHandler(Environment env, ListenerContainerPauseService pause,
                                        RunEventQuarantine quarantine) {
        int attempts = env.getProperty("raw-ended-worker.retry-attempts", Integer.class, 3);
        long inputDelay = env.getProperty("raw-ended-worker.input-retry-delay-ms", Long.class, 5000L);
        long transientDelay = env.getProperty("raw-ended-worker.retry-delay-ms", Long.class, 1000L);
        if (attempts < 1 || attempts > 10 || inputDelay < 1 || inputDelay > 300_000
                || transientDelay < 0 || transientDelay > 300_000) {
            throw new IllegalArgumentException("Invalid raw-ended retry policy");
        }
        var handler = new PartitionPausingErrorHandler((record, failure) -> quarantine.quarantine(record, failure),
                new FixedBackOff(transientDelay, attempts - 1L), pause);
        handler.defaultFalse();
        handler.addRetryableExceptions(RetryableInputException.class, IOException.class);
        handler.setBackOffFunction((record, failure) -> switch (EndedWorkerFailurePolicy.classify(failure)) {
            case INPUT_PENDING -> new FixedBackOff(inputDelay, FixedBackOff.UNLIMITED_ATTEMPTS);
            case TRANSIENT -> new FixedBackOff(transientDelay, attempts - 1L);
            case INVALID -> new FixedBackOff(0, 0);
        });
        handler.setCommitRecovered(true);
        handler.setAckAfterHandle(false);
        return handler;
    }
}

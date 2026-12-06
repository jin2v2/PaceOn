package com.isixs.paceon.worker.service;

import com.isixs.paceon.worker.running.lake.LocalLakeStore;
import com.isixs.paceon.worker.running.raw.HdfsRawRunInputSource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Explicit opt-in; existing local/split workers keep their current behavior. No DDL initializer. */
@Configuration(proxyBeanMethods = false)
@Profile({"service-worker-local", "service-worker-dev"})
@EnableScheduling
public class ServiceWorkerConfiguration {
    @Bean ServicePipeline.Connections serviceConnections(Environment env) {
        String url = env.getRequiredProperty("PACEON_WORKER_JDBC_URL");
        if (development(env)) verifyDevelopmentJdbcUrl(url, allowedHosts(env, "PACEON_WORKER_DB_ALLOWED_HOSTS"));
        else if (!url.matches("jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/paceon_worker_test"))
            throw new IllegalArgumentException("service-worker-local requires a loopback paceon_worker_test database");
        Properties properties = new Properties();
        properties.put("user", env.getRequiredProperty("PACEON_WORKER_DB_USER"));
        properties.put("password", env.getRequiredProperty("PACEON_WORKER_DB_PASSWORD"));
        properties.put("connectTimeout", "5"); properties.put("socketTimeout", "40");
        properties.put("ApplicationName", "paceon-worker-only");
        return () -> DriverManager.getConnection(url, properties);
    }

    @Bean ServiceModelClient serviceModelClient(Environment env) {
        boolean development = development(env);
        String origin = env.getProperty("PACEON_WORKER_MODEL_ORIGIN", "http://127.0.0.1:8091");
        String token = development ? env.getRequiredProperty("PACEON_MODEL_SERVICE_TOKEN")
                : env.getProperty("PACEON_MODEL_SERVICE_TOKEN");
        Set<String> hosts = development ? allowedHosts(env, "PACEON_WORKER_MODEL_ALLOWED_HOSTS")
                : Set.of("localhost", "127.0.0.1", "[::1]");
        boolean requireHttps = env.getProperty("PACEON_WORKER_MODEL_REQUIRE_HTTPS", Boolean.class, development);
        long timeoutSeconds = boundedLong(env, "PACEON_WORKER_MODEL_ANALYSIS_TIMEOUT_SECONDS", 90, 5, 300);
        return new ServiceModelClient(URI.create(origin), token, hosts, requireHttps, Duration.ofSeconds(timeoutSeconds));
    }

    @Bean ServicePipeline servicePipeline(ServicePipeline.Connections connections, ServiceModelClient model,
                                           RankingSnapshotService rankingSnapshotService,
                                           Environment env) throws Exception {
        String root = env.getProperty("PACEON_WORKER_ARCHIVE_MIRROR");
        HdfsRawRunInputSource archive = root == null ? null : new HdfsRawRunInputSource(new LocalLakeStore(Path.of(root)));
        var inputs = new ServiceInputs(env.getProperty("PACEON_WORKER_TZ_OFFSET_MIN", Integer.class, 540), "service-source-v1", archive);
        return new ServicePipeline(connections, inputs, model, rankingSnapshotService);
    }

    @Bean RankingSnapshotService rankingSnapshotService() {
        return new RankingSnapshotService();
    }

    @Bean RankingWeekCloseService rankingWeekCloseService(
            ServicePipeline.Connections connections,
            RankingSnapshotService rankingSnapshotService
    ) {
        return new RankingWeekCloseService(connections, rankingSnapshotService);
    }

    @Bean(destroyMethod = "close") KafkaProducer<String, String> serviceReportProducer(Environment env) {
        Properties p = new Properties();
        p.put("bootstrap.servers", env.getRequiredProperty("PACEON_WORKER_KAFKA_BOOTSTRAP"));
        p.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
        p.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
        p.put("acks", "all"); p.put("enable.idempotence", "true");
        p.put("delivery.timeout.ms", "15000"); p.put("request.timeout.ms", "5000"); p.put("max.block.ms", "5000");
        return new KafkaProducer<>(p);
    }

    @Bean ReportOutbox serviceOutbox(ServicePipeline.Connections connections, KafkaProducer<String, String> producer, Environment env) {
        String topic = reportTopic(env);
        return new ReportOutbox(connections, (id, key, payload) -> {
            var record = new ProducerRecord<String, String>(topic, key, payload);
            record.headers().add("event_id", id.toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add("schema_version", "1".getBytes(StandardCharsets.UTF_8));
            record.headers().add("trace_id", id.toString().getBytes(StandardCharsets.UTF_8));
            producer.send(record).get(20, TimeUnit.SECONDS);
        });
    }

    @Bean Poller servicePoller(ServicePipeline pipeline, ReportOutbox outbox,
                               ServicePipeline.Connections connections, ServiceModelClient model,
                               Environment env) throws Exception {
        verifyDependencies(connections, model, env.getRequiredProperty("PACEON_WORKER_KAFKA_BOOTSTRAP"),
                reportTopic(env), Path.of(env.getProperty("PACEON_WORKER_READY_FILE", "/tmp/paceon-worker-ready")));
        long retryBackoffMs = boundedLong(env, "PACEON_WORKER_ANALYSIS_RETRY_BACKOFF_MS", 30_000, 1_000, 600_000);
        return new Poller(pipeline, outbox, Duration.ofMillis(retryBackoffMs));
    }

    static long boundedLong(Environment env, String property, long fallback, long minimum, long maximum) {
        Long value = env.getProperty(property, Long.class, fallback);
        if (value == null || value < minimum || value > maximum) {
            throw new IllegalArgumentException(property + " must be between " + minimum + " and " + maximum);
        }
        return value;
    }

    static boolean development(Environment env) {
        return Arrays.asList(env.getActiveProfiles()).contains("service-worker-dev");
    }

    static Set<String> allowedHosts(Environment env, String property) {
        String value = env.getRequiredProperty(property);
        Set<String> hosts = Arrays.stream(value.split(","))
                .map(String::strip).filter(host -> !host.isEmpty()).map(host -> host.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        if (hosts.isEmpty()) throw new IllegalArgumentException(property + " must contain an explicit host");
        return hosts;
    }

    static void verifyDevelopmentJdbcUrl(String url, Set<String> allowedHosts) {
        if (!url.startsWith("jdbc:")) throw new IllegalArgumentException("Invalid development worker JDBC URL");
        URI uri = URI.create(url.substring("jdbc:".length()));
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"postgresql".equals(uri.getScheme()) || !allowedHosts.contains(host) || uri.getPort() == 0
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || uri.getPath() == null || uri.getPath().length() < 2) {
            throw new IllegalArgumentException("Invalid development worker JDBC URL");
        }
    }

    static String reportTopic(Environment env) {
        String topic = env.getRequiredProperty("PACEON_WORKER_REPORT_TOPIC");
        if (development(env)) {
            if (!"paceon.dev.run.report.ready.v2".equals(topic))
                throw new IllegalArgumentException("Development worker requires paceon.dev.run.report.ready.v2");
        } else if (!topic.startsWith("paceon.dev.") || !topic.endsWith("run.report.ready")) {
            throw new IllegalArgumentException("An isolated paceon.dev.*run.report.ready topic is required");
        }
        return topic;
    }

    static void verifyDependencies(ServicePipeline.Connections connections, ServiceModelClient model,
                                   String bootstrapServers, String topic, Path readyFile) throws Exception {
        Files.deleteIfExists(readyFile);
        try (var connection = connections.open(); var statement = connection.createStatement()) {
            for (String table : List.of("public.users", "public.run_sessions", "public.run_chunks",
                    "public.phone_events", "public.run_results", "public.runner_state_current", "public.rankings",
                    "public.badges", "public.user_badges",
                    "paceon_worker.analysis_inputs", "paceon_worker.analysis_checkpoints", "paceon_worker.report_outbox")) {
                try (var rows = statement.executeQuery("SELECT 1 FROM " + table + " LIMIT 0")) {
                    // Executing the query verifies that both the relation and read permission exist.
                }
            }
        }
        var info = model.info();
        for (String field : List.of("adapter_version", "algo_version", "config_hash")) {
            if (!info.path(field).isTextual() || info.path(field).asText().isBlank())
                throw new IllegalArgumentException("Model info contract is incomplete");
        }
        try (AdminClient admin = AdminClient.create(java.util.Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, "5000",
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, "10000"))) {
            admin.describeTopics(List.of(topic)).allTopicNames().get(10, TimeUnit.SECONDS);
        }
        Path parent = readyFile.getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(readyFile, "ready\n", StandardCharsets.UTF_8);
    }

    static final class Poller {
        private static final Logger LOG = LoggerFactory.getLogger(Poller.class);
        private final ServicePipeline pipeline;
        private final ReportOutbox outbox;
        private final Duration retryBackoff;
        Poller(ServicePipeline pipeline, ReportOutbox outbox, Duration retryBackoff) {
            this.pipeline = pipeline;
            this.outbox = outbox;
            this.retryBackoff = retryBackoff;
        }
        @Scheduled(fixedDelayString = "${PACEON_WORKER_POLL_MS:5000}")
        public void poll() {
            try {
                // No identifiers, raw observations or exception messages containing credentials in logs.
                for (int id : pipeline.candidates(20, retryBackoff)) {
                    try { LOG.debug("worker analysis outcome={}", pipeline.process(id)); }
                    catch (Exception e) { LOG.warn("worker analysis retry type={}", e.getClass().getSimpleName()); }
                }
            } catch (Exception e) { LOG.warn("worker reconciliation retry type={}", e.getClass().getSimpleName()); }
            try { outbox.drain(100); }
            catch (Exception e) { LOG.warn("worker outbox retry type={}", e.getClass().getSimpleName()); }
        }
    }
}

package com.isixs.paceon.worker.service;

import static org.assertj.core.api.Assertions.*;
import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import com.isixs.paceon.worker.results.WorkerRoleGuard;

class ServiceWorkerBoundaryTest {
    @Test void sharedDatabaseAndRemoteModelAreNotAcceptedByLocalProfile() {
        var config = new ServiceWorkerConfiguration();
        assertThatThrownBy(() -> config.serviceConnections(new MockEnvironment()
                .withProperty("PACEON_WORKER_JDBC_URL", "jdbc:postgresql://localhost:15432/paceon")))
                .isInstanceOf(IllegalArgumentException.class);
        for (String origin : new String[]{"https://example.com", "http://user@localhost:8091", "http://localhost:8091?path=x"}) {
            assertThatThrownBy(() -> new ServiceModelClient(URI.create(origin))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void developmentProfileAcceptsOnlyExplicitServiceHostsAndVersionedTopic() {
        var config = new ServiceWorkerConfiguration();
        var accepted = new MockEnvironment()
                .withProperty("PACEON_WORKER_JDBC_URL", "jdbc:postgresql://postgres:5432/paceon_dev")
                .withProperty("PACEON_WORKER_DB_ALLOWED_HOSTS", "postgres")
                .withProperty("PACEON_WORKER_DB_USER", "worker")
                .withProperty("PACEON_WORKER_DB_PASSWORD", "not-used-by-this-boundary-test")
                .withProperty("PACEON_WORKER_REPORT_TOPIC", "paceon.dev.run.report.ready.v2");
        accepted.setActiveProfiles("service-worker-dev");
        assertThatCode(() -> config.serviceConnections(accepted)).doesNotThrowAnyException();
        assertThat(config.reportTopic(accepted)).isEqualTo("paceon.dev.run.report.ready.v2");

        var rejected = new MockEnvironment()
                .withProperty("PACEON_WORKER_JDBC_URL", "jdbc:postgresql://localhost:5432/paceon_dev")
                .withProperty("PACEON_WORKER_DB_ALLOWED_HOSTS", "postgres")
                .withProperty("PACEON_WORKER_REPORT_TOPIC", "run.report.ready");
        rejected.setActiveProfiles("service-worker-dev");
        assertThatThrownBy(() -> config.serviceConnections(rejected)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.reportTopic(rejected)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void legacyAndServiceWritersCannotOwnSameRunAtTheSameTime() {
        for (String serviceProfile : Set.of("service-worker-local", "service-worker-dev")) {
            for (String profile : Set.of("result-worker-local", "raw-ended-worker-local", "raw-ended-worker-dev", "ended-worker-local", "ended-worker-dev")) {
                assertThatThrownBy(() -> WorkerRoleGuard.verify(Set.of(serviceProfile, profile)))
                        .isInstanceOf(IllegalStateException.class);
            }
        }
        assertThatCode(() -> WorkerRoleGuard.verify(Set.of("service-worker-local"))).doesNotThrowAnyException();
        assertThatCode(() -> WorkerRoleGuard.verify(Set.of("service-worker-dev"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> WorkerRoleGuard.verify(Set.of("service-worker-local", "service-worker-dev")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test void modelTimeoutAndRetryBackoffStayWithinOperationalBounds() {
        var config = new ServiceWorkerConfiguration();
        assertThat(config.boundedLong(new MockEnvironment(),
                "PACEON_WORKER_MODEL_ANALYSIS_TIMEOUT_SECONDS", 90, 5, 300)).isEqualTo(90);
        assertThatThrownBy(() -> config.boundedLong(new MockEnvironment()
                .withProperty("PACEON_WORKER_MODEL_ANALYSIS_TIMEOUT_SECONDS", "301"),
                "PACEON_WORKER_MODEL_ANALYSIS_TIMEOUT_SECONDS", 90, 5, 300))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.boundedLong(new MockEnvironment()
                .withProperty("PACEON_WORKER_ANALYSIS_RETRY_BACKOFF_MS", "999"),
                "PACEON_WORKER_ANALYSIS_RETRY_BACKOFF_MS", 30_000, 1_000, 600_000))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

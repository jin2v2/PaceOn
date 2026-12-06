package com.isixs.paceon.worker.running;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class WorkerNamingTest {
    private static final WorkerNaming DEV = new WorkerNaming("paceon.dev.", "paceon-dev-ended-");
    private static final WorkerNaming PROD = new WorkerNaming("paceon.prod.", "paceon-prod-ended-");

    @Test void acceptsTopicAndGroupOfItsOwnEnvironment() {
        assertThatCode(() -> DEV.verify("paceon.dev.run.ended.v2", "paceon-dev-ended-v2"))
                .doesNotThrowAnyException();
    }

    @Test void refusesAnotherEnvironmentTopic() {
        assertThatThrownBy(() -> DEV.verify("paceon.prod.run.ended.v2", "paceon-dev-ended-v2"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("paceon.dev.");
        assertThatThrownBy(() -> PROD.verify("paceon.dev.run.ended.v2", "paceon-prod-ended-v2"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void refusesAnotherEnvironmentGroupEvenWhenTheTopicMatches() {
        assertThatThrownBy(() -> DEV.verify("paceon.dev.run.ended.v2", "paceon-prod-ended-v2"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("paceon-dev-ended-");
    }

    @Test void refusesAPrefixThatWouldDisableTheGuard() {
        assertThatThrownBy(() -> new WorkerNaming("", "paceon-dev-ended-"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkerNaming("paceon.dev.", " "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void keepsTheLocalFixtureNamingUnchanged() {
        WorkerNaming local = new WorkerNaming("dev.", "paceon-ended-local-");
        local.verify("dev.run.ended.java-test", "paceon-ended-local-java-test");
        assertThat(local.topicPrefix()).isEqualTo("dev.");
    }
}

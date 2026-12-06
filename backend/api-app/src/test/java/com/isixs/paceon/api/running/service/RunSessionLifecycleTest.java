package com.isixs.paceon.api.running.service;

import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import com.isixs.paceon.domain.running.type.StreamEndRegistrationResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RunSessionLifecycleTest {

    @Test
    void recordsActualSampleTimesAndKeepsStreamEndDeclarationImmutable() {
        RunSession session = RunSession.create(
                1,
                null,
                UUID.randomUUID(),
                RunType.TEST_EASY20,
                Instant.parse("2026-09-17T02:59:00Z")
        );
        session.recordStartedAt(Instant.parse("2026-09-17T03:00:02Z"));
        session.recordStartedAt(Instant.parse("2026-09-17T03:00:01Z"));

        assertThat(session.getStartedAt())
                .isEqualTo(Instant.parse("2026-09-17T03:00:01Z"));
        assertThat(session.getStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(session.registerStreamEnd(
                3,
                3,
                Instant.parse("2026-09-17T03:00:05Z")
        )).isEqualTo(StreamEndRegistrationResult.STORED);
        assertThat(session.registerStreamEnd(
                3,
                3,
                Instant.parse("2026-09-17T03:00:06Z")
        )).isEqualTo(StreamEndRegistrationResult.UNCHANGED);
        assertThat(session.registerStreamEnd(
                4,
                4,
                Instant.parse("2026-09-17T03:00:07Z")
        )).isEqualTo(StreamEndRegistrationResult.CONFLICT);

        session.markEnded(Instant.parse("2026-09-17T03:00:03Z"));

        assertThat(session.getEndedAt())
                .isEqualTo(Instant.parse("2026-09-17T03:00:03Z"));
        assertThat(session.getStatus()).isEqualTo(RunStatus.ENDED);
    }
}

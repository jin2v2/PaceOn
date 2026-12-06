package com.isixs.paceon.api.running.repository;

import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class RunSessionRecoveryRepositoryTest {

    @Autowired
    private RunSessionRepository runSessionRepository;

    @Test
    void excludesLegacyEndedSessionsWithoutCompletenessMetadata() {
        Instant endedAt = Instant.parse("2026-09-17T03:00:03Z");
        RunSession legacySession = endedSession(1, endedAt);
        RunSession recoverableSession = endedSession(2, endedAt.plusSeconds(1));
        recoverableSession.registerStreamEnd(
                100,
                99L,
                Instant.parse("2026-09-17T03:00:05Z")
        );
        runSessionRepository.saveAllAndFlush(List.of(legacySession, recoverableSession));

        List<RunSession> result = runSessionRepository.findRecoverableEndedSessions(
                RunStatus.ENDED,
                endedAt.minusSeconds(1),
                endedAt.plusSeconds(2),
                0L,
                PageRequest.of(0, 100)
        );

        assertThat(result).containsExactly(recoverableSession);
    }

    private RunSession endedSession(Integer userId, Instant endedAt) {
        RunSession session = RunSession.create(
                userId,
                null,
                UUID.randomUUID(),
                RunType.DAILY,
                endedAt.minusSeconds(60)
        );
        session.recordStartedAt(endedAt.minusSeconds(60));
        session.markEnded(endedAt);
        return session;
    }
}

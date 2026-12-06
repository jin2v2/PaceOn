package com.isixs.paceon.api.badge.repository;

import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.BadgeRunFact;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import com.isixs.paceon.domain.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class RunResultRepositoryTest {

    @Autowired EntityManager entityManager;
    @Autowired RunResultRepository runResultRepository;

    @Test
    void findsOnlyCompletedRunResultsForBadgeEvaluation() {
        User user = User.createGoogleUser("badge-repository-user", Instant.parse("2026-09-01T00:00:00Z"));
        entityManager.persist(user);

        RunSession completed = runSession(user.getId(), RunStatus.COMPLETED, "2026-09-10T01:00:00Z");
        RunSession processing = runSession(user.getId(), RunStatus.PROCESSING, "2026-09-11T01:00:00Z");
        entityManager.persist(completed);
        entityManager.persist(processing);
        entityManager.flush();

        entityManager.persist(result(completed.getId(), "5010.25"));
        entityManager.persist(result(processing.getId(), "7000.00"));
        entityManager.flush();
        entityManager.clear();

        List<BadgeRunFact> facts = runResultRepository.findBadgeRunFacts(user.getId(), RunStatus.COMPLETED);

        assertThat(facts).hasSize(1);
        assertThat(facts.get(0).runSessionId()).isEqualTo(completed.getId());
        assertThat(facts.get(0).distanceM()).isEqualByComparingTo("5010.25");
        assertThat(facts.get(0).runType()).isEqualTo(RunType.DAILY);
        assertThat(facts.get(0).prescriptionId()).isNull();
    }

    private RunSession runSession(Integer userId, RunStatus status, String startedAt) {
        Instant start = Instant.parse(startedAt);
        RunSession session = RunSession.create(userId, null, UUID.randomUUID(), RunType.DAILY, start.minusSeconds(10));
        ReflectionTestUtils.setField(session, "status", status);
        ReflectionTestUtils.setField(session, "startedAt", start);
        ReflectionTestUtils.setField(session, "endedAt", start.plusSeconds(1_800));
        return session;
    }

    private RunResult result(Long runSessionId, String distanceMeters) {
        return RunResult.create(
                runSessionId,
                new BigDecimal(distanceMeters),
                1_900,
                1_800,
                360,
                null,
                Map.of("status", "READY"),
                Instant.parse("2026-09-12T00:00:00Z")
        );
    }
}

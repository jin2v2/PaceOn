package com.isixs.paceon.api.report.repository;

import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.WeeklyRunFact;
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
class WeeklyReportRepositoryTest {

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private RunResultRepository runResultRepository;

    @Test
    void selectsOnlyOwnedCompletedResultsInsideHalfOpenPeriod() {
        User owner = User.createGoogleUser("weekly-owner", Instant.parse("2026-08-01T00:00:00Z"));
        User other = User.createGoogleUser("weekly-other", Instant.parse("2026-08-01T00:00:01Z"));
        entityManager.persist(owner);
        entityManager.persist(other);

        Instant from = Instant.parse("2026-08-30T15:00:00Z");
        Instant to = Instant.parse("2026-09-20T15:00:00Z");
        RunSession atStart = session(owner.getId(), RunStatus.COMPLETED, from);
        RunSession inside = session(owner.getId(), RunStatus.COMPLETED, from.plusSeconds(60));
        RunSession atEnd = session(owner.getId(), RunStatus.COMPLETED, to);
        RunSession processing = session(owner.getId(), RunStatus.PROCESSING, from.plusSeconds(120));
        RunSession otherUsers = session(other.getId(), RunStatus.COMPLETED, from.plusSeconds(180));
        RunSession withoutResult = session(owner.getId(), RunStatus.COMPLETED, from.plusSeconds(240));
        entityManager.persist(atStart);
        entityManager.persist(inside);
        entityManager.persist(atEnd);
        entityManager.persist(processing);
        entityManager.persist(otherUsers);
        entityManager.persist(withoutResult);
        entityManager.flush();

        entityManager.persist(result(atStart.getId(), "1000.00", 360));
        entityManager.persist(result(inside.getId(), "5000.00", 1_800));
        entityManager.persist(result(atEnd.getId(), "2000.00", 720));
        entityManager.persist(result(processing.getId(), "3000.00", 1_080));
        entityManager.persist(result(otherUsers.getId(), "4000.00", 1_440));
        entityManager.flush();
        entityManager.clear();

        List<WeeklyRunFact> facts = runResultRepository.findWeeklyRunFacts(
                owner.getId(),
                RunStatus.COMPLETED,
                from,
                to
        );

        assertThat(facts).hasSize(2);
        assertThat(facts).extracting(WeeklyRunFact::endedAt)
                .containsExactly(from, from.plusSeconds(60));
        assertThat(facts).extracting(WeeklyRunFact::distanceM)
                .containsExactly(new BigDecimal("1000.00"), new BigDecimal("5000.00"));
    }

    @Test
    void assignsSundayNightRunToNewWeekWhenItEndsOnMonday() {
        User owner = User.createGoogleUser(
                "weekly-cross-midnight",
                Instant.parse("2026-08-01T00:00:00Z")
        );
        entityManager.persist(owner);

        Instant mondayStartInSeoul = Instant.parse("2026-09-13T15:00:00Z");
        RunSession crossMidnight = session(
                owner.getId(),
                RunStatus.COMPLETED,
                mondayStartInSeoul.plusSeconds(1_200)
        );
        ReflectionTestUtils.setField(
                crossMidnight,
                "startedAt",
                mondayStartInSeoul.minusSeconds(600)
        );
        entityManager.persist(crossMidnight);
        entityManager.flush();
        entityManager.persist(result(crossMidnight.getId(), "5000.00", 1_800));
        entityManager.flush();
        entityManager.clear();

        List<WeeklyRunFact> facts = runResultRepository.findWeeklyRunFacts(
                owner.getId(),
                RunStatus.COMPLETED,
                mondayStartInSeoul,
                mondayStartInSeoul.plusSeconds(7 * 24 * 60 * 60)
        );

        assertThat(facts).hasSize(1);
        assertThat(facts.get(0).endedAt())
                .isEqualTo(mondayStartInSeoul.plusSeconds(1_200));
    }

    private RunSession session(Integer userId, RunStatus status, Instant endedAt) {
        RunSession session = RunSession.create(
                userId,
                null,
                UUID.randomUUID(),
                RunType.DAILY,
                endedAt.minusSeconds(1_900)
        );
        ReflectionTestUtils.setField(session, "status", status);
        ReflectionTestUtils.setField(session, "startedAt", endedAt.minusSeconds(1_800));
        ReflectionTestUtils.setField(session, "endedAt", endedAt);
        return session;
    }

    private RunResult result(Long runSessionId, String distanceM, int durationS) {
        return RunResult.create(
                runSessionId,
                new BigDecimal(distanceM),
                durationS,
                durationS,
                360,
                (short) 150,
                Map.of("summary", Map.of()),
                Instant.parse("2026-09-20T16:00:00Z")
        );
    }
}

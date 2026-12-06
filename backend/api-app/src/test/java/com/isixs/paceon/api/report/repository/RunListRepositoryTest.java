package com.isixs.paceon.api.report.repository;

import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunListRow;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import com.isixs.paceon.domain.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class RunListRepositoryTest {

    private static final Set<RunStatus> LISTED_STATUSES = Set.of(
            RunStatus.ENDED,
            RunStatus.PROCESSING,
            RunStatus.COMPLETED,
            RunStatus.FAILED
    );

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private RunSessionRepository runSessionRepository;

    @Test
    void joinsSummaryOrdersStablyAndAppliesOwnershipStatusTypeAndCursor() {
        User owner = User.createGoogleUser("run-list-owner", Instant.parse("2026-09-01T00:00:00Z"));
        User other = User.createGoogleUser("run-list-other", Instant.parse("2026-09-01T00:00:01Z"));
        entityManager.persist(owner);
        entityManager.persist(other);

        Instant sameStart = Instant.parse("2026-09-19T03:00:00Z");
        RunSession olderId = runSession(owner.getId(), RunType.DAILY, RunStatus.COMPLETED, sameStart);
        RunSession newerId = runSession(owner.getId(), RunType.DAILY, RunStatus.ENDED, sameStart);
        RunSession testRun = runSession(
                owner.getId(),
                RunType.TEST_6MIN,
                RunStatus.COMPLETED,
                Instant.parse("2026-09-19T02:00:00Z")
        );
        RunSession active = runSession(
                owner.getId(),
                RunType.DAILY,
                RunStatus.RUNNING,
                Instant.parse("2026-09-19T04:00:00Z")
        );
        RunSession otherUsers = runSession(
                other.getId(),
                RunType.DAILY,
                RunStatus.COMPLETED,
                Instant.parse("2026-09-19T05:00:00Z")
        );
        entityManager.persist(olderId);
        entityManager.persist(newerId);
        entityManager.persist(testRun);
        entityManager.persist(active);
        entityManager.persist(otherUsers);
        entityManager.flush();

        entityManager.persist(result(olderId.getId(), "5100.25"));
        entityManager.persist(result(testRun.getId(), "1600.00"));
        entityManager.persist(result(otherUsers.getId(), "9000.00"));
        entityManager.flush();
        entityManager.clear();

        List<RunListRow> all = runSessionRepository.findRunListRows(
                owner.getId(),
                LISTED_STATUSES,
                null,
                PageRequest.of(0, 10)
        );

        assertThat(all).extracting(RunListRow::runSessionId)
                .containsExactly(newerId.getId(), olderId.getId(), testRun.getId());
        assertThat(all.get(0).hasResult()).isFalse();
        assertThat(all.get(1).hasResult()).isTrue();
        assertThat(all.get(1).distanceM()).isEqualByComparingTo("5100.25");
        assertThat(all.get(1).durationS()).isEqualTo(1_800);

        List<RunListRow> dailyOnly = runSessionRepository.findRunListRows(
                owner.getId(),
                LISTED_STATUSES,
                RunType.DAILY,
                PageRequest.of(0, 10)
        );
        assertThat(dailyOnly).extracting(RunListRow::runSessionId)
                .containsExactly(newerId.getId(), olderId.getId());

        List<RunListRow> afterFirst = runSessionRepository.findRunListRowsBefore(
                owner.getId(),
                LISTED_STATUSES,
                null,
                sameStart,
                newerId.getId(),
                PageRequest.of(0, 10)
        );
        assertThat(afterFirst).extracting(RunListRow::runSessionId)
                .containsExactly(olderId.getId(), testRun.getId());
    }

    private RunSession runSession(
            Integer userId,
            RunType runType,
            RunStatus status,
            Instant startedAt
    ) {
        RunSession session = RunSession.create(
                userId,
                null,
                UUID.randomUUID(),
                runType,
                startedAt.minusSeconds(10)
        );
        ReflectionTestUtils.setField(session, "status", status);
        ReflectionTestUtils.setField(session, "startedAt", startedAt);
        if (status != RunStatus.RUNNING) {
            ReflectionTestUtils.setField(session, "endedAt", startedAt.plusSeconds(1_900));
        }
        return session;
    }

    private RunResult result(Long runSessionId, String distanceMeters) {
        return RunResult.create(
                runSessionId,
                new BigDecimal(distanceMeters),
                1_900,
                1_800,
                360,
                (short) 150,
                Map.of("verdict", Map.of("label", "계획대로")),
                Instant.parse("2026-09-19T06:00:00Z")
        );
    }
}

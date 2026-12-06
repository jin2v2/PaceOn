package com.isixs.paceon.api.testrun.repository;

import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.repository.TestRunAttemptRow;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import com.isixs.paceon.domain.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class TestRunStatusRepositoryTest {

    private static final Set<RunType> TEST_TYPES = Set.of(
            RunType.TEST_EASY20,
            RunType.TEST_6MIN,
            RunType.TEST_12MIN,
            RunType.RETEST_12MIN
    );

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private RunSessionRepository runSessionRepository;

    @Test
    void selectsOnlyOwnedTestAttemptsInNewestFirstOrder() {
        User owner = User.createGoogleUser("test-status-owner", Instant.parse("2026-09-01T00:00:00Z"));
        User other = User.createGoogleUser("test-status-other", Instant.parse("2026-09-01T00:00:01Z"));
        entityManager.persist(owner);
        entityManager.persist(other);

        RunSession olderR1 = session(owner.getId(), RunType.TEST_EASY20, RunStatus.FAILED, "2026-09-18T00:00:00Z");
        RunSession newerR1 = session(owner.getId(), RunType.TEST_EASY20, RunStatus.COMPLETED, "2026-09-19T00:00:00Z");
        RunSession r2 = session(owner.getId(), RunType.TEST_6MIN, RunStatus.PROCESSING, "2026-09-20T00:00:00Z");
        RunSession retest = session(owner.getId(), RunType.RETEST_12MIN, RunStatus.CREATED, "2026-09-21T00:00:00Z");
        RunSession daily = session(owner.getId(), RunType.DAILY, RunStatus.COMPLETED, "2026-09-21T01:00:00Z");
        RunSession otherUsers = session(other.getId(), RunType.TEST_12MIN, RunStatus.COMPLETED, "2026-09-21T02:00:00Z");
        entityManager.persist(olderR1);
        entityManager.persist(newerR1);
        entityManager.persist(r2);
        entityManager.persist(retest);
        entityManager.persist(daily);
        entityManager.persist(otherUsers);
        entityManager.flush();
        entityManager.clear();

        List<TestRunAttemptRow> attempts = runSessionRepository.findTestRunAttempts(owner.getId(), TEST_TYPES);

        assertThat(attempts).extracting(TestRunAttemptRow::runSessionId)
                .containsExactly(retest.getId(), r2.getId(), newerR1.getId(), olderR1.getId());
        assertThat(attempts).extracting(TestRunAttemptRow::runType)
                .containsExactly(
                        RunType.RETEST_12MIN,
                        RunType.TEST_6MIN,
                        RunType.TEST_EASY20,
                        RunType.TEST_EASY20
                );
        assertThat(attempts).extracting(TestRunAttemptRow::status)
                .containsExactly(
                        RunStatus.CREATED,
                        RunStatus.PROCESSING,
                        RunStatus.COMPLETED,
                        RunStatus.FAILED
                );
    }

    private RunSession session(
            Integer userId,
            RunType runType,
            RunStatus status,
            String createdAt
    ) {
        RunSession session = RunSession.create(
                userId,
                runType == RunType.DAILY ? (long) UUID.randomUUID().hashCode() : null,
                UUID.randomUUID(),
                runType,
                Instant.parse(createdAt)
        );
        ReflectionTestUtils.setField(session, "status", status);
        return session;
    }
}

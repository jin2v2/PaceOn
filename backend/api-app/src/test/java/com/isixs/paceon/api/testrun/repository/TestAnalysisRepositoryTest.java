package com.isixs.paceon.api.testrun.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TestAnalysisRepositoryTest {

    private final TestAnalysisRepository repository = new TestAnalysisRepository(
            mock(JdbcClient.class),
            new ObjectMapper()
    );

    @Test
    void parsesModelOwnedInitialTestProjection() {
        UUID r1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        UUID r3 = UUID.randomUUID();
        String json = """
                {
                  "initialization_status": "READY",
                  "tests": {
                    "r1": {"status": "COMPLETED", "run_id": "%s"},
                    "r2": {"status": "COMPLETED", "run_id": "%s"},
                    "r3": {"status": "COMPLETED", "run_id": "%s"}
                  },
                  "invalid_test_reasons": {"%s": "INVALID_TEST_REQUIRES_RETRY"},
                  "retest_due_at": "2026-10-20"
                }
                """.formatted(r1, r2, r3, r2);

        TestAnalysisSnapshot result = repository.parse(
                json,
                "READY",
                "fingerprint",
                Instant.parse("2026-09-22T00:00:00Z"),
                15
        ).orElseThrow();

        assertThat(result.initializationStatus()).isEqualTo(TestInitializationStatus.READY);
        assertThat(result.test(RunType.TEST_EASY20).status()).isEqualTo(TestStepStatus.COMPLETED);
        assertThat(result.test(RunType.TEST_6MIN).runId()).isEqualTo(r2);
        assertThat(result.invalidTestReasons()).containsEntry(r2, "INVALID_TEST_REQUIRES_RETRY");
        assertThat(result.retestDueAt()).isEqualTo(LocalDate.parse("2026-10-20"));
        assertThat(result.hasCompletedInitialTests()).isTrue();
    }

    @Test
    void rejectsProjectionThatDoesNotContainAllThreeTestObjects() {
        String json = """
                {
                  "initialization_status": "IN_PROGRESS",
                  "tests": {
                    "r1": {"status": "COMPLETED", "run_id": "00000000-0000-0000-0000-000000000001"}
                  },
                  "invalid_test_reasons": {},
                  "retest_due_at": null
                }
                """;

        assertThat(repository.parse(
                json,
                "READY",
                "fingerprint",
                Instant.parse("2026-09-22T00:00:00Z"),
                15
        )).isEmpty();
    }
}

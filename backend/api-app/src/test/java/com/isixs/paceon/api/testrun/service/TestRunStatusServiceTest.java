package com.isixs.paceon.api.testrun.service;

import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.testrun.dto.TestRunStatusData;
import com.isixs.paceon.api.testrun.repository.TestAnalysisSnapshot;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.repository.TestRunAttemptRow;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class TestRunStatusServiceTest {

    private static final int USER_ID = 15;
    private static final Instant NOW = Instant.parse("2026-09-21T00:00:00Z");

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private InitialTestReadinessService readinessService;

    private TestRunStatusService service;

    @BeforeEach
    void setUp() {
        service = new TestRunStatusService(
                runSessionRepository,
                readinessService,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void returnsNotStartedAndMakesR1AvailableWhenNoAttemptExists() {
        givenAttempts(List.of());
        givenReadiness(null, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.initializationStatus()).isEqualTo(TestInitializationStatus.NOT_STARTED);
        assertThat(result.tests().r1().status()).isEqualTo(TestStepStatus.AVAILABLE);
        assertThat(result.tests().r2().status()).isEqualTo(TestStepStatus.LOCKED);
        assertThat(result.tests().r3().status()).isEqualTo(TestStepStatus.LOCKED);
        assertThat(result.nextRunType()).isEqualTo(RunType.TEST_EASY20);
        assertThat(result.retestDueAt()).isNull();
    }

    @Test
    void exposesNewRunningAttemptWithoutSuggestingDuplicateRun() {
        TestRunAttemptRow r1 = attempt(1, RunType.TEST_EASY20, RunStatus.PAUSED, "2026-09-21T01:00:00Z");
        givenAttempts(List.of(r1));
        givenReadiness(null, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.initializationStatus()).isEqualTo(TestInitializationStatus.IN_PROGRESS);
        assertThat(result.tests().r1().status()).isEqualTo(TestStepStatus.RUNNING);
        assertThat(result.tests().r1().runId()).isEqualTo(r1.runId());
        assertThat(result.nextRunType()).isNull();
    }

    @Test
    void usesModelProjectionToUnlockTestsAndRepeatInvalidStep() {
        TestAnalysisSnapshot analysis = analysis(
                TestInitializationStatus.IN_PROGRESS,
                Map.of(
                        RunType.TEST_EASY20, modelStep(TestStepStatus.COMPLETED, runId(RunType.TEST_EASY20, 1)),
                        RunType.TEST_6MIN, modelStep(TestStepStatus.INVALID, runId(RunType.TEST_6MIN, 2)),
                        RunType.TEST_12MIN, modelStep(TestStepStatus.LOCKED, null)
                ),
                Map.of(runId(RunType.TEST_6MIN, 2), "INVALID_TEST_REQUIRES_RETRY"),
                null
        );
        givenAttempts(List.of(
                attempt(2, RunType.TEST_6MIN, RunStatus.FAILED, "2026-09-20T00:00:00Z"),
                attempt(1, RunType.TEST_EASY20, RunStatus.COMPLETED, "2026-09-19T00:00:00Z")
        ));
        givenReadiness(analysis, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.tests().r1().status()).isEqualTo(TestStepStatus.COMPLETED);
        assertThat(result.tests().r2().status()).isEqualTo(TestStepStatus.INVALID);
        assertThat(result.tests().r3().status()).isEqualTo(TestStepStatus.LOCKED);
        assertThat(result.nextRunType()).isEqualTo(RunType.TEST_6MIN);
    }

    @Test
    void convertsLegacyBeginnerReadyToInProgressAndOpensR2() {
        TestAnalysisSnapshot analysis = analysis(
                TestInitializationStatus.BEGINNER_READY,
                Map.of(
                        RunType.TEST_EASY20, modelStep(TestStepStatus.COMPLETED, runId(RunType.TEST_EASY20, 1)),
                        RunType.TEST_6MIN, modelStep(TestStepStatus.AVAILABLE, null),
                        RunType.TEST_12MIN, modelStep(TestStepStatus.LOCKED, null)
                ),
                Map.of(),
                LocalDate.parse("2026-10-16")
        );
        givenAttempts(List.of(attempt(
                1,
                RunType.TEST_EASY20,
                RunStatus.COMPLETED,
                "2026-09-19T00:00:00Z"
        )));
        givenReadiness(analysis, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.initializationStatus()).isEqualTo(TestInitializationStatus.IN_PROGRESS);
        assertThat(result.tests().r2().status()).isEqualTo(TestStepStatus.AVAILABLE);
        assertThat(result.tests().r3().status()).isEqualTo(TestStepStatus.LOCKED);
        assertThat(result.nextRunType()).isEqualTo(RunType.TEST_6MIN);
        assertThat(result.retestDueAt()).isNull();
    }

    @Test
    void waitsForUsableRunnerStateAfterAllThreeTestsAreValidated() {
        TestAnalysisSnapshot analysis = completedAnalysis(LocalDate.parse("2026-10-20"));
        givenAttempts(completedInitialAttempts());
        givenReadiness(analysis, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.initializationStatus()).isEqualTo(TestInitializationStatus.IN_PROGRESS);
        assertThat(result.tests().r1().status()).isEqualTo(TestStepStatus.COMPLETED);
        assertThat(result.tests().r2().status()).isEqualTo(TestStepStatus.COMPLETED);
        assertThat(result.tests().r3().status()).isEqualTo(TestStepStatus.COMPLETED);
        assertThat(result.nextRunType()).isNull();
        assertThat(result.retestDueAt()).isNull();
    }

    @Test
    void returnsReadyAndSchedulesDueRetestAfterCommonReadinessPasses() {
        TestAnalysisSnapshot analysis = completedAnalysis(LocalDate.parse("2026-09-21"));
        givenAttempts(completedInitialAttempts());
        givenReadiness(analysis, true);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.initializationStatus()).isEqualTo(TestInitializationStatus.READY);
        assertThat(result.retestDueAt()).isEqualTo(LocalDate.parse("2026-09-21"));
        assertThat(result.nextRunType()).isEqualTo(RunType.RETEST_12MIN);
    }

    @Test
    void overlaysNewRetryOnInvalidModelProjection() {
        TestAnalysisSnapshot analysis = analysis(
                TestInitializationStatus.IN_PROGRESS,
                Map.of(
                        RunType.TEST_EASY20, modelStep(TestStepStatus.COMPLETED, runId(RunType.TEST_EASY20, 1)),
                        RunType.TEST_6MIN, modelStep(TestStepStatus.INVALID, runId(RunType.TEST_6MIN, 2)),
                        RunType.TEST_12MIN, modelStep(TestStepStatus.LOCKED, null)
                ),
                Map.of(runId(RunType.TEST_6MIN, 2), "INVALID_TEST_REQUIRES_RETRY"),
                null
        );
        TestRunAttemptRow retry = attempt(3, RunType.TEST_6MIN, RunStatus.PAUSED, "2026-09-21T01:00:00Z");
        givenAttempts(List.of(
                retry,
                attempt(2, RunType.TEST_6MIN, RunStatus.FAILED, "2026-09-20T00:00:00Z"),
                attempt(1, RunType.TEST_EASY20, RunStatus.COMPLETED, "2026-09-19T00:00:00Z")
        ));
        givenReadiness(analysis, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.tests().r2().status()).isEqualTo(TestStepStatus.RUNNING);
        assertThat(result.tests().r2().runId()).isEqualTo(retry.runId());
        assertThat(result.nextRunType()).isNull();
    }

    @Test
    void doesNotTreatInfrastructureFailureAsInvalidTest() {
        TestAnalysisSnapshot analysis = analysis(
                TestInitializationStatus.IN_PROGRESS,
                Map.of(
                        RunType.TEST_EASY20, modelStep(TestStepStatus.COMPLETED, runId(RunType.TEST_EASY20, 1)),
                        RunType.TEST_6MIN, modelStep(TestStepStatus.AVAILABLE, null),
                        RunType.TEST_12MIN, modelStep(TestStepStatus.LOCKED, null)
                ),
                Map.of(),
                null
        );
        TestRunAttemptRow failed = attempt(2, RunType.TEST_6MIN, RunStatus.FAILED, "2026-09-21T01:00:00Z");
        givenAttempts(List.of(
                failed,
                attempt(1, RunType.TEST_EASY20, RunStatus.COMPLETED, "2026-09-19T00:00:00Z")
        ));
        givenReadiness(analysis, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.tests().r2().status()).isEqualTo(TestStepStatus.PROCESSING);
        assertThat(result.tests().r2().reportStatus()).isEqualTo(ReportStatus.FAILED);
        assertThat(result.nextRunType()).isNull();
    }

    @Test
    void exposesMetadataForSelectedValidAttemptDespiteNewerFailedAttempt() {
        UUID selectedRunId = runId(RunType.TEST_EASY20, 1);
        TestAnalysisSnapshot analysis = analysis(
                TestInitializationStatus.IN_PROGRESS,
                Map.of(RunType.TEST_EASY20, modelStep(TestStepStatus.COMPLETED, selectedRunId)),
                Map.of(),
                null
        );
        TestRunAttemptRow failed = new TestRunAttemptRow(
                4L, runId(RunType.TEST_EASY20, 4), RunType.TEST_EASY20, RunStatus.FAILED,
                NOW.minusSeconds(60), NOW.minusSeconds(30), null
        );
        Instant selectedEndedAt = NOW.minusSeconds(3600);
        TestRunAttemptRow selected = new TestRunAttemptRow(
                1L, selectedRunId, RunType.TEST_EASY20, RunStatus.COMPLETED,
                NOW.minusSeconds(7200), selectedEndedAt, 1L
        );
        givenAttempts(List.of(failed, selected));
        givenReadiness(analysis, false);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.tests().r1().status()).isEqualTo(TestStepStatus.COMPLETED);
        assertThat(result.tests().r1().runId()).isEqualTo(selectedRunId);
        assertThat(result.tests().r1().reportStatus()).isEqualTo(ReportStatus.READY);
        assertThat(result.tests().r1().endedAt()).isEqualTo(selectedEndedAt);
        assertThat(result.tests().r2().status()).isEqualTo(TestStepStatus.AVAILABLE);
    }

    @Test
    void suggestsRetestRetryOnlyWhenModelMarksAttemptInvalid() {
        TestRunAttemptRow retest = attempt(4, RunType.RETEST_12MIN, RunStatus.FAILED, "2026-09-20T16:00:00Z");
        TestAnalysisSnapshot analysis = withInvalidReason(
                completedAnalysis(LocalDate.parse("2026-09-21")),
                retest.runId()
        );
        List<TestRunAttemptRow> attempts = new java.util.ArrayList<>(completedInitialAttempts());
        attempts.add(0, retest);
        givenAttempts(attempts);
        givenReadiness(analysis, true);

        TestRunStatusData result = service.get(USER_ID);

        assertThat(result.nextRunType()).isEqualTo(RunType.RETEST_12MIN);
    }

    @Test
    void rejectsMissingUserIdBeforeRepositoryLookup() {
        assertThatThrownBy(() -> service.get(null)).isInstanceOf(NullPointerException.class);
        verifyNoInteractions(runSessionRepository, readinessService);
    }

    private void givenAttempts(List<TestRunAttemptRow> attempts) {
        given(runSessionRepository.findTestRunAttempts(org.mockito.ArgumentMatchers.eq(USER_ID), anySet()))
                .willReturn(attempts);
    }

    private void givenReadiness(TestAnalysisSnapshot analysis, boolean ready) {
        given(readinessService.inspect(USER_ID)).willReturn(new InitialTestReadiness(
                Optional.ofNullable(analysis),
                Optional.empty(),
                ready
        ));
    }

    private List<TestRunAttemptRow> completedInitialAttempts() {
        return List.of(
                attempt(3, RunType.TEST_12MIN, RunStatus.COMPLETED, "2026-09-20T00:00:00Z"),
                attempt(2, RunType.TEST_6MIN, RunStatus.COMPLETED, "2026-09-19T00:00:00Z"),
                attempt(1, RunType.TEST_EASY20, RunStatus.COMPLETED, "2026-09-18T00:00:00Z")
        );
    }

    private TestAnalysisSnapshot completedAnalysis(LocalDate retestDueAt) {
        return analysis(
                TestInitializationStatus.READY,
                Map.of(
                        RunType.TEST_EASY20, modelStep(TestStepStatus.COMPLETED, runId(RunType.TEST_EASY20, 1)),
                        RunType.TEST_6MIN, modelStep(TestStepStatus.COMPLETED, runId(RunType.TEST_6MIN, 2)),
                        RunType.TEST_12MIN, modelStep(TestStepStatus.COMPLETED, runId(RunType.TEST_12MIN, 3))
                ),
                Map.of(),
                retestDueAt
        );
    }

    private TestAnalysisSnapshot withInvalidReason(TestAnalysisSnapshot source, UUID runId) {
        return new TestAnalysisSnapshot(
                source.initializationStatus(),
                source.tests(),
                Map.of(runId, "INVALID_TEST_REQUIRES_RETRY"),
                source.retestDueAt(),
                source.analysisStatus(),
                source.inputFingerprint(),
                source.checkedAt()
        );
    }

    private TestAnalysisSnapshot analysis(
            TestInitializationStatus initializationStatus,
            Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> sourceTests,
            Map<UUID, String> invalidReasons,
            LocalDate retestDueAt
    ) {
        Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> tests = new EnumMap<>(RunType.class);
        tests.putAll(sourceTests);
        return new TestAnalysisSnapshot(
                initializationStatus,
                tests,
                invalidReasons,
                retestDueAt,
                "READY",
                "fingerprint",
                NOW
        );
    }

    private TestAnalysisSnapshot.AnalyzedTestStep modelStep(TestStepStatus status, UUID runId) {
        return new TestAnalysisSnapshot.AnalyzedTestStep(status, runId);
    }

    private TestRunAttemptRow attempt(long id, RunType type, RunStatus status, String createdAt) {
        return new TestRunAttemptRow(
                id,
                runId(type, id),
                type,
                status,
                Instant.parse(createdAt)
        );
    }

    private UUID runId(RunType type, long id) {
        return UUID.nameUUIDFromBytes((type.name() + id).getBytes(StandardCharsets.UTF_8));
    }
}

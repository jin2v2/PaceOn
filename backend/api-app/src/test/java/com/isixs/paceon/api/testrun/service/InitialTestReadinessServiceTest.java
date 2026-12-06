package com.isixs.paceon.api.testrun.service;

import com.isixs.paceon.api.testrun.repository.TestAnalysisRepository;
import com.isixs.paceon.api.testrun.repository.TestAnalysisSnapshot;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import com.isixs.paceon.domain.runnerstate.repository.RunnerStateCurrentRepository;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class InitialTestReadinessServiceTest {

    private static final int USER_ID = 15;

    @Mock
    private TestAnalysisRepository testAnalysisRepository;

    @Mock
    private RunnerStateCurrentRepository runnerStateRepository;

    @Mock
    private RunnerStateCurrent runnerState;

    private InitialTestReadinessService service;

    @BeforeEach
    void setUp() {
        service = new InitialTestReadinessService(testAnalysisRepository, runnerStateRepository);
    }

    @Test
    void acceptsBeginnerTierAfterAllThreeTestsAreModelValidated() {
        givenInputs(analysis(TestInitializationStatus.READY, "READY", completedTests()), state("READY", "beginner"));

        InitialTestReadiness result = service.inspect(USER_ID);

        assertThat(result.ready()).isTrue();
        assertThat(result.readyRunnerState()).contains(runnerState);
    }

    @Test
    void rejectsLegacyBeginnerReadyShortcut() {
        Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> tests = completedTests();
        tests.put(RunType.TEST_6MIN, step(TestStepStatus.LOCKED, null));
        tests.put(RunType.TEST_12MIN, step(TestStepStatus.LOCKED, null));
        givenInputs(analysis(TestInitializationStatus.BEGINNER_READY, "READY", tests), state("BEGINNER_READY", "beginner"));

        InitialTestReadiness result = service.inspect(USER_ID);

        assertThat(result.ready()).isFalse();
        assertThat(result.readyRunnerState()).isEmpty();
    }

    @Test
    void rejectsMissingModelValidatedTestEvenWhenStateClaimsReady() {
        Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> tests = completedTests();
        tests.put(RunType.TEST_6MIN, step(TestStepStatus.AVAILABLE, null));
        givenInputs(analysis(TestInitializationStatus.READY, "READY", tests), state("READY", "beginner"));

        assertThat(service.inspect(USER_ID).ready()).isFalse();
    }

    @Test
    void rejectsAnalysisThatIsNotLatestReadyResult() {
        givenInputs(analysis(TestInitializationStatus.READY, "WAITING", completedTests()), state("READY", "intermediate"));

        assertThat(service.inspect(USER_ID).ready()).isFalse();
    }

    @Test
    void rejectsStateWithoutReadyInitializationMarker() {
        givenInputs(analysis(TestInitializationStatus.READY, "READY", completedTests()), state("IN_PROGRESS", "intermediate"));

        assertThat(service.inspect(USER_ID).ready()).isFalse();
    }

    @Test
    void rejectsReusedRunIdAcrossInitialTests() {
        UUID duplicated = UUID.randomUUID();
        Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> tests = completedTests();
        tests.put(RunType.TEST_EASY20, step(TestStepStatus.COMPLETED, duplicated));
        tests.put(RunType.TEST_6MIN, step(TestStepStatus.COMPLETED, duplicated));
        givenInputs(analysis(TestInitializationStatus.READY, "READY", tests), state("READY", "intermediate"));

        assertThat(service.inspect(USER_ID).ready()).isFalse();
    }

    private void givenInputs(TestAnalysisSnapshot analysis, Map<String, Object> state) {
        given(testAnalysisRepository.findByUserId(USER_ID)).willReturn(Optional.of(analysis));
        given(runnerStateRepository.findById(USER_ID)).willReturn(Optional.of(runnerState));
        given(runnerState.getStateJson()).willReturn(state);
    }

    private TestAnalysisSnapshot analysis(
            TestInitializationStatus initializationStatus,
            String analysisStatus,
            Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> tests
    ) {
        return new TestAnalysisSnapshot(
                initializationStatus,
                tests,
                Map.of(),
                LocalDate.parse("2026-10-20"),
                analysisStatus,
                "fingerprint",
                Instant.parse("2026-09-22T00:00:00Z")
        );
    }

    private Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> completedTests() {
        Map<RunType, TestAnalysisSnapshot.AnalyzedTestStep> tests = new EnumMap<>(RunType.class);
        tests.put(RunType.TEST_EASY20, step(TestStepStatus.COMPLETED, UUID.randomUUID()));
        tests.put(RunType.TEST_6MIN, step(TestStepStatus.COMPLETED, UUID.randomUUID()));
        tests.put(RunType.TEST_12MIN, step(TestStepStatus.COMPLETED, UUID.randomUUID()));
        return tests;
    }

    private TestAnalysisSnapshot.AnalyzedTestStep step(TestStepStatus status, UUID runId) {
        return new TestAnalysisSnapshot.AnalyzedTestStep(status, runId);
    }

    private Map<String, Object> state(String initializationStatus, String tier) {
        return Map.of(
                "initialization_status", initializationStatus,
                "tier", tier,
                "confidence", "medium",
                "zones", List.of(Map.of("zone", "Z1"))
        );
    }
}

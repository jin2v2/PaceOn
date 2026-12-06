package com.isixs.paceon.api.testrun.service;

import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.testrun.dto.TestRunStatusData;
import com.isixs.paceon.api.testrun.dto.TestStepStatusData;
import com.isixs.paceon.api.testrun.dto.TestStepsData;
import com.isixs.paceon.api.testrun.repository.TestAnalysisSnapshot;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.repository.TestRunAttemptRow;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class TestRunStatusService {

    static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

    private static final List<RunType> INITIAL_TEST_TYPES = List.of(
            RunType.TEST_EASY20,
            RunType.TEST_6MIN,
            RunType.TEST_12MIN
    );
    private static final Set<RunType> QUERIED_TEST_TYPES = Set.of(
            RunType.TEST_EASY20,
            RunType.TEST_6MIN,
            RunType.TEST_12MIN,
            RunType.RETEST_12MIN
    );

    private final RunSessionRepository runSessionRepository;
    private final InitialTestReadinessService readinessService;
    private final Clock clock;

    public TestRunStatusService(
            RunSessionRepository runSessionRepository,
            InitialTestReadinessService readinessService,
            Clock clock
    ) {
        this.runSessionRepository = runSessionRepository;
        this.readinessService = readinessService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public TestRunStatusData get(Integer userId) {
        Objects.requireNonNull(userId);

        List<TestRunAttemptRow> attempts = runSessionRepository.findTestRunAttempts(
                userId,
                QUERIED_TEST_TYPES
        );
        Map<RunType, AttemptHistory> histories = histories(attempts);
        InitialTestReadiness readiness = readinessService.inspect(userId);
        TestAnalysisSnapshot analysis = readiness.analysis().orElse(null);

        TestStepStatusData r1 = step(histories, RunType.TEST_EASY20, true, analysis);
        TestStepStatusData r2 = step(
                histories,
                RunType.TEST_6MIN,
                r1.status() == TestStepStatus.COMPLETED,
                analysis
        );
        TestStepStatusData r3 = step(
                histories,
                RunType.TEST_12MIN,
                r1.status() == TestStepStatus.COMPLETED
                        && r2.status() == TestStepStatus.COMPLETED,
                analysis
        );
        TestInitializationStatus initializationStatus = initializationStatus(
                attempts,
                analysis,
                readiness.ready()
        );
        LocalDate retestDueAt = readiness.ready() && analysis != null
                ? analysis.retestDueAt()
                : null;
        RunType nextRunType = nextRunType(
                initializationStatus,
                List.of(r1, r2, r3),
                histories.get(RunType.RETEST_12MIN),
                retestDueAt,
                analysis
        );

        return new TestRunStatusData(
                initializationStatus,
                new TestStepsData(r1, r2, r3),
                nextRunType,
                retestDueAt
        );
    }

    private Map<RunType, AttemptHistory> histories(List<TestRunAttemptRow> attempts) {
        Map<RunType, AttemptHistory> histories = new EnumMap<>(RunType.class);
        for (TestRunAttemptRow attempt : attempts) {
            histories.computeIfAbsent(attempt.runType(), ignored -> new AttemptHistory())
                    .add(attempt);
        }
        return histories;
    }

    private TestStepStatusData step(
            Map<RunType, AttemptHistory> histories,
            RunType runType,
            boolean available,
            TestAnalysisSnapshot analysis
    ) {
        AttemptHistory history = histories.get(runType);
        TestAnalysisSnapshot.AnalyzedTestStep analyzed = analysis == null
                ? null
                : analysis.test(runType);

        if (analyzed != null && analyzed.status() == TestStepStatus.COMPLETED) {
            return stepData(TestStepStatus.COMPLETED, analyzed.runId(), history);
        }
        if (history != null && isNewerThanAnalysis(history.latest, analysis)) {
            return stepData(
                    attemptStatus(history.latest, analysis),
                    history.latest.runId(), history
            );
        }
        if (analyzed != null) {
            TestStepStatus status = normalizeAvailability(analyzed.status(), available);
            return stepData(status, analyzed.runId(), history);
        }
        if (history != null) {
            return stepData(
                    attemptStatus(history.latest, null),
                    history.latest.runId(), history
            );
        }
        return stepData(
                available ? TestStepStatus.AVAILABLE : TestStepStatus.LOCKED,
                null, history
        );
    }

    private TestStepStatusData stepData(TestStepStatus status, UUID runId, AttemptHistory history) {
        TestRunAttemptRow attempt = history == null || runId == null ? null : history.byId.get(runId);
        if (attempt == null) return new TestStepStatusData(status, runId);
        return new TestStepStatusData(status, runId, reportStatus(attempt), attempt.endedAt());
    }

    private ReportStatus reportStatus(TestRunAttemptRow attempt) {
        return switch (attempt.status()) {
            case CREATED, RUNNING, PAUSED -> ReportStatus.PENDING;
            case ENDED, PROCESSING -> ReportStatus.PROCESSING;
            case COMPLETED -> attempt.resultRunSessionId() == null ? ReportStatus.PROCESSING : ReportStatus.READY;
            case FAILED -> ReportStatus.FAILED;
        };
    }

    private boolean isNewerThanAnalysis(
            TestRunAttemptRow attempt,
            TestAnalysisSnapshot analysis
    ) {
        return analysis == null || attempt.createdAt().isAfter(analysis.checkedAt());
    }

    private TestStepStatus attemptStatus(
            TestRunAttemptRow attempt,
            TestAnalysisSnapshot analysis
    ) {
        if (analysis != null && analysis.invalidTestReasons().containsKey(attempt.runId())) {
            return TestStepStatus.INVALID;
        }
        return switch (attempt.status()) {
            case CREATED, RUNNING, PAUSED -> TestStepStatus.RUNNING;
            case ENDED, PROCESSING, COMPLETED, FAILED -> TestStepStatus.PROCESSING;
        };
    }

    private TestStepStatus normalizeAvailability(TestStepStatus status, boolean available) {
        if (status == TestStepStatus.AVAILABLE || status == TestStepStatus.LOCKED) {
            return available ? TestStepStatus.AVAILABLE : TestStepStatus.LOCKED;
        }
        return status;
    }

    private TestInitializationStatus initializationStatus(
            List<TestRunAttemptRow> attempts,
            TestAnalysisSnapshot analysis,
            boolean ready
    ) {
        if (ready) {
            return TestInitializationStatus.READY;
        }
        boolean hasInitialAttempt = attempts.stream()
                .anyMatch(attempt -> INITIAL_TEST_TYPES.contains(attempt.runType()));
        if (!hasInitialAttempt
                && (analysis == null
                || analysis.initializationStatus() == TestInitializationStatus.NOT_STARTED)) {
            return TestInitializationStatus.NOT_STARTED;
        }
        return TestInitializationStatus.IN_PROGRESS;
    }

    private RunType nextRunType(
            TestInitializationStatus initializationStatus,
            List<TestStepStatusData> steps,
            AttemptHistory retestHistory,
            LocalDate retestDueAt,
            TestAnalysisSnapshot analysis
    ) {
        if (initializationStatus == TestInitializationStatus.READY) {
            return nextRetestRunType(retestHistory, retestDueAt, analysis);
        }

        for (int index = 0; index < steps.size(); index++) {
            TestStepStatus status = steps.get(index).status();
            if (status == TestStepStatus.COMPLETED) {
                continue;
            }
            if (status == TestStepStatus.AVAILABLE || status == TestStepStatus.INVALID) {
                return INITIAL_TEST_TYPES.get(index);
            }
            return null;
        }
        return null;
    }

    private RunType nextRetestRunType(
            AttemptHistory retestHistory,
            LocalDate retestDueAt,
            TestAnalysisSnapshot analysis
    ) {
        if (retestDueAt == null) {
            return null;
        }
        LocalDate today = LocalDate.now(clock.withZone(SERVICE_ZONE));
        if (today.isBefore(retestDueAt)) {
            return null;
        }
        if (retestHistory == null) {
            return RunType.RETEST_12MIN;
        }

        TestRunAttemptRow latest = retestHistory.latest;
        LocalDate attemptedAt = latest.createdAt().atZone(SERVICE_ZONE).toLocalDate();
        if (attemptedAt.isBefore(retestDueAt)) {
            return RunType.RETEST_12MIN;
        }
        if (analysis != null && analysis.invalidTestReasons().containsKey(latest.runId())) {
            return RunType.RETEST_12MIN;
        }
        return null;
    }

    private static final class AttemptHistory {

        private TestRunAttemptRow latest;
        private final Map<UUID, TestRunAttemptRow> byId = new HashMap<>();

        private void add(TestRunAttemptRow attempt) {
            byId.put(attempt.runId(), attempt);
            if (latest == null) {
                latest = attempt;
            }
        }
    }
}

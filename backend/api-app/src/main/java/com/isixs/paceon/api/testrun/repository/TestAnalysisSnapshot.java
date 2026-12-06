package com.isixs.paceon.api.testrun.repository;

import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;
import com.isixs.paceon.domain.running.type.RunType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Latest model-owned projection for the initial running tests. */
public record TestAnalysisSnapshot(
        TestInitializationStatus initializationStatus,
        Map<RunType, AnalyzedTestStep> tests,
        Map<UUID, String> invalidTestReasons,
        LocalDate retestDueAt,
        String analysisStatus,
        String inputFingerprint,
        Instant checkedAt
) {

    public TestAnalysisSnapshot {
        Objects.requireNonNull(initializationStatus);
        Objects.requireNonNull(tests);
        Objects.requireNonNull(invalidTestReasons);
        Objects.requireNonNull(analysisStatus);
        Objects.requireNonNull(inputFingerprint);
        Objects.requireNonNull(checkedAt);

        tests = Collections.unmodifiableMap(new EnumMap<>(tests));
        invalidTestReasons = Collections.unmodifiableMap(new LinkedHashMap<>(invalidTestReasons));
    }

    public AnalyzedTestStep test(RunType runType) {
        return tests.get(runType);
    }

    public boolean hasCompletedInitialTests() {
        AnalyzedTestStep r1 = tests.get(RunType.TEST_EASY20);
        AnalyzedTestStep r2 = tests.get(RunType.TEST_6MIN);
        AnalyzedTestStep r3 = tests.get(RunType.TEST_12MIN);
        if (!completed(r1) || !completed(r2) || !completed(r3)) {
            return false;
        }
        return !r1.runId().equals(r2.runId())
                && !r1.runId().equals(r3.runId())
                && !r2.runId().equals(r3.runId());
    }

    private boolean completed(AnalyzedTestStep step) {
        return step != null && step.status() == TestStepStatus.COMPLETED && step.runId() != null;
    }

    public record AnalyzedTestStep(TestStepStatus status, UUID runId) {
        public AnalyzedTestStep {
            Objects.requireNonNull(status);
        }
    }
}

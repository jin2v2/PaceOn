package com.isixs.paceon.api.testrun.service;

import com.isixs.paceon.api.testrun.repository.TestAnalysisSnapshot;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;

import java.util.Objects;
import java.util.Optional;

public record InitialTestReadiness(
        Optional<TestAnalysisSnapshot> analysis,
        Optional<RunnerStateCurrent> runnerState,
        boolean ready
) {

    public InitialTestReadiness {
        Objects.requireNonNull(analysis);
        Objects.requireNonNull(runnerState);
    }

    public Optional<RunnerStateCurrent> readyRunnerState() {
        return ready ? runnerState : Optional.empty();
    }
}

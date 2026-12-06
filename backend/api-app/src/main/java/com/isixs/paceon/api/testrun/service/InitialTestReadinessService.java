package com.isixs.paceon.api.testrun.service;

import com.isixs.paceon.api.testrun.repository.TestAnalysisRepository;
import com.isixs.paceon.api.testrun.repository.TestAnalysisSnapshot;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import com.isixs.paceon.domain.runnerstate.repository.RunnerStateCurrentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class InitialTestReadinessService {

    private final TestAnalysisRepository testAnalysisRepository;
    private final RunnerStateCurrentRepository runnerStateRepository;

    public InitialTestReadinessService(
            TestAnalysisRepository testAnalysisRepository,
            RunnerStateCurrentRepository runnerStateRepository
    ) {
        this.testAnalysisRepository = testAnalysisRepository;
        this.runnerStateRepository = runnerStateRepository;
    }

    @Transactional(readOnly = true)
    public InitialTestReadiness inspect(Integer userId) {
        Objects.requireNonNull(userId);
        Optional<TestAnalysisSnapshot> analysis = testAnalysisRepository.findByUserId(userId);
        Optional<RunnerStateCurrent> runnerState = runnerStateRepository.findById(userId);
        boolean analysisReady = analysis.filter(this::isReadyAnalysis).isPresent();
        boolean stateReady = runnerState.map(RunnerStateCurrent::getStateJson)
                .filter(this::isUsableState)
                .isPresent();
        boolean ready = analysisReady && stateReady;
        return new InitialTestReadiness(analysis, runnerState, ready);
    }

    private boolean isReadyAnalysis(TestAnalysisSnapshot analysis) {
        return "READY".equals(analysis.analysisStatus())
                && analysis.initializationStatus() == TestInitializationStatus.READY
                && analysis.hasCompletedInitialTests();
    }

    private boolean isUsableState(Map<String, Object> state) {
        if (state == null || state.isEmpty()) {
            return false;
        }
        return "READY".equals(state.get("initialization_status"))
                && isNonBlankString(state.get("tier"))
                && isNonBlankString(state.get("confidence"))
                && state.get("zones") instanceof List<?> zones
                && !zones.isEmpty();
    }

    private boolean isNonBlankString(Object value) {
        return value instanceof String text && !text.isBlank();
    }
}

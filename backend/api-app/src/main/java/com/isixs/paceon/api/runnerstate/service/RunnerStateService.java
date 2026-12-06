package com.isixs.paceon.api.runnerstate.service;

import com.isixs.paceon.api.runnerstate.dto.RunnerStateData;
import com.isixs.paceon.api.testrun.service.InitialTestReadiness;
import com.isixs.paceon.api.testrun.service.InitialTestReadinessService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
public class RunnerStateService {

    private static final Logger log = LoggerFactory.getLogger(RunnerStateService.class);

    private final InitialTestReadinessService readinessService;

    public RunnerStateService(InitialTestReadinessService readinessService) {
        this.readinessService = readinessService;
    }

    @Transactional(readOnly = true)
    public RunnerStateData get(Integer userId) {
        Objects.requireNonNull(userId);
        InitialTestReadiness readiness = readinessService.inspect(userId);
        return readiness.readyRunnerState()
                .map(RunnerStateData::ready)
                .orElseGet(() -> {
                    if (readiness.analysis().isPresent() || readiness.runnerState().isPresent()) {
                        log.warn("Initial tests or runner state are not ready. user_id={}, analysis_status={}",
                                userId,
                                readiness.analysis().map(value -> value.analysisStatus()).orElse("MISSING"));
                    }
                    return RunnerStateData.notReady();
                });
    }
}

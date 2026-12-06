package com.isixs.paceon.api.report.service;

import com.isixs.paceon.api.report.dto.RunReportData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class RunReportService {

    private static final Logger log = LoggerFactory.getLogger(RunReportService.class);

    private final RunSessionRepository runSessionRepository;
    private final RunResultRepository runResultRepository;

    public RunReportService(
            RunSessionRepository runSessionRepository,
            RunResultRepository runResultRepository
    ) {
        this.runSessionRepository = runSessionRepository;
        this.runResultRepository = runResultRepository;
    }

    @Transactional(readOnly = true)
    public RunReportData get(Integer userId, UUID runId) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);

        RunSession session = runSessionRepository.findByRunUuidAndUserId(runId, userId)
                .orElseThrow(RunApiException::runNotFound);

        return switch (session.getStatus()) {
            case CREATED, RUNNING, PAUSED -> RunReportData.pending(session);
            case ENDED, PROCESSING -> RunReportData.processing(session);
            case COMPLETED -> completed(session);
            case FAILED -> RunReportData.failed(session);
        };
    }

    private RunReportData completed(RunSession session) {
        return runResultRepository.findById(session.getId())
                .map(result -> RunReportData.ready(session, result))
                .orElseGet(() -> {
                    log.warn(
                            "Completed run has no result; returning PROCESSING. run_session_id={}, run_id={}",
                            session.getId(),
                            session.getRunUuid()
                    );
                    return RunReportData.processing(session);
                });
    }
}

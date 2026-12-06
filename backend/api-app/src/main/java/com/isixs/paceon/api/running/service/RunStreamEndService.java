package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.RunStreamEndData;
import com.isixs.paceon.api.running.dto.RunStreamEndRequest;
import com.isixs.paceon.api.running.dto.RunStreamEndResult;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.StreamEndRegistrationResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class RunStreamEndService {

    private static final String STREAM_END_TYPE = "RUN_METRICS_STREAM_ENDED";
    private static final int SCHEMA_VERSION = 2;

    private final RunSessionRepository runSessionRepository;
    private final RunTransferStatusService runTransferStatusService;
    private final RunCompletionService runCompletionService;

    public RunStreamEndService(
            RunSessionRepository runSessionRepository,
            RunTransferStatusService runTransferStatusService,
            RunCompletionService runCompletionService
    ) {
        this.runSessionRepository = runSessionRepository;
        this.runTransferStatusService = runTransferStatusService;
        this.runCompletionService = runCompletionService;
    }

    @Transactional
    public RunStreamEndResult end(
            Integer userId,
            UUID runId,
            RunStreamEndRequest request
    ) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);
        Objects.requireNonNull(request);
        validateRequest(runId, request);

        RunSession runSession = runSessionRepository
                .findOwnedByRunUuidForUpdate(runId, userId)
                .orElseThrow(RunApiException::runNotFound);

        StreamEndRegistrationResult registration = runSession.registerStreamEnd(
                request.totalSampleCount(),
                request.lastSequence(),
                Instant.now()
        );
        if (registration == StreamEndRegistrationResult.CONFLICT) {
            throw RunApiException.streamEndConflict();
        }
        RunTransferStatusData status = runTransferStatusService.getForDeclaredStream(runSession);
        boolean processingStarted = runCompletionService.completeIfReady(runSession, status);
        return new RunStreamEndResult(
                RunStreamEndData.from(status, processingStarted),
                registration == StreamEndRegistrationResult.UNCHANGED
        );
    }

    private void validateRequest(UUID runId, RunStreamEndRequest request) {
        if (!STREAM_END_TYPE.equals(request.type())) {
            throw RunApiException.invalidBatch("type은 RUN_METRICS_STREAM_ENDED여야 합니다.");
        }
        if (request.schemaVersion() != SCHEMA_VERSION) {
            throw RunApiException.invalidBatch("schemaVersion은 2여야 합니다.");
        }
        if (!runId.equals(request.clientRunId())) {
            throw RunApiException.invalidBatch("경로 run_id와 본문 clientRunId가 일치하지 않습니다.");
        }
        if (request.totalSampleCount() < 1 || request.lastSequence() < 0) {
            throw RunApiException.invalidBatch("종료 선언에는 1개 이상의 샘플이 필요합니다.");
        }

        long firstSequence;
        try {
            firstSequence = Math.addExact(
                    Math.subtractExact(
                            request.lastSequence(),
                            request.totalSampleCount().longValue()
                    ),
                    1L
            );
        } catch (ArithmeticException exception) {
            throw RunApiException.invalidBatch("종료 선언의 샘플 범위를 확인해 주세요.");
        }
        if (firstSequence < 0) {
            throw RunApiException.invalidBatch("totalSampleCount와 lastSequence가 일치하지 않습니다.");
        }
    }
}

package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.RunTransferStatus;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunEndedPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class RunCompletionService {

    private final RunTransferStatusService runTransferStatusService;
    private final RunChunkRepository runChunkRepository;
    private final RunBatchParser runBatchParser;
    private final RunChunkBodyCodec runChunkBodyCodec;
    private final RunEndedPublisher runEndedPublisher;

    public RunCompletionService(
            RunTransferStatusService runTransferStatusService,
            RunChunkRepository runChunkRepository,
            RunBatchParser runBatchParser,
            RunChunkBodyCodec runChunkBodyCodec,
            RunEndedPublisher runEndedPublisher
    ) {
        this.runTransferStatusService = runTransferStatusService;
        this.runChunkRepository = runChunkRepository;
        this.runBatchParser = runBatchParser;
        this.runChunkBodyCodec = runChunkBodyCodec;
        this.runEndedPublisher = runEndedPublisher;
    }

    public boolean completeIfReady(RunSession runSession) {
        Objects.requireNonNull(runSession);
        if (runSession.getStreamEndReceivedAt() == null) {
            return false;
        }

        RunTransferStatusData status = runTransferStatusService.getForSession(runSession);
        return completeIfReady(runSession, status);
    }

    public boolean completeIfReady(
            RunSession runSession,
            RunTransferStatusData status
    ) {
        Objects.requireNonNull(runSession);
        Objects.requireNonNull(status);
        if (status.transferStatus() != RunTransferStatus.COMPLETE) {
            return false;
        }

        Long runSessionId = Objects.requireNonNull(
                runSession.getId(),
                "영속화된 러닝 세션에 ID가 없습니다."
        );
        Long lastSequence = Objects.requireNonNull(
                runSession.getLastSequence(),
                "종료 선언에 마지막 순번이 없습니다."
        );
        Instant endedAt = runSession.getEndedAt();
        if (endedAt == null) {
            endedAt = findLastSampleCapturedAt(runSessionId, lastSequence);
        }
        runSession.markEnded(endedAt);

        publishAfterCommit(runSession, endedAt);
        return true;
    }

    private Instant findLastSampleCapturedAt(Long runSessionId, Long lastSequence) {
        List<RunChunk> chunks = runChunkRepository.findOverlapping(
                runSessionId,
                lastSequence,
                lastSequence
        );
        for (RunChunk chunk : chunks) {
            byte[] body = chunk.getBody();
            if (body == null) {
                continue;
            }
            try {
                Instant capturedAt = runBatchParser
                        .parse(runChunkBodyCodec.decompress(body))
                        .capturedAt(lastSequence);
                if (capturedAt != null) {
                    return capturedAt;
                }
            } catch (RunApiException | IllegalStateException ignored) {
                // 동일 순번을 포함한 다른 청크가 있으면 계속 탐색한다.
            }
        }
        throw RunApiException.transferStateInconsistent();
    }

    private void publishAfterCommit(RunSession runSession, Instant endedAt) {
        UUID runId = Objects.requireNonNull(runSession.getRunUuid());
        Long runSessionId = Objects.requireNonNull(runSession.getId());
        Integer userId = Objects.requireNonNull(runSession.getUserId());
        Long lastSequence = Objects.requireNonNull(
                runSession.getLastSequence(),
                "종료 선언에 마지막 순번이 없습니다."
        );
        Integer totalSampleCount = Objects.requireNonNull(
                runSession.getExpectedSampleCount(),
                "종료 선언에 전체 샘플 수가 없습니다."
        );
        Runnable publish = () -> runEndedPublisher.publishStreamComplete(
                runId,
                runSessionId,
                userId,
                endedAt,
                lastSequence,
                totalSampleCount
        );
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publish.run();
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publish.run();
            }
        });
    }
}

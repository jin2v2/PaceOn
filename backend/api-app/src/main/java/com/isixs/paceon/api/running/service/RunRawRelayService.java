package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunRawPublisher;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;
import java.util.UUID;

@Service
public class RunRawRelayService {

    private final RunChunkRepository runChunkRepository;
    private final RunSessionRepository runSessionRepository;
    private final RunChunkBodyCodec runChunkBodyCodec;
    private final RunRawPublisher runRawPublisher;
    private final RunRawRelayStatusService relayStatusService;

    public RunRawRelayService(
            RunChunkRepository runChunkRepository,
            RunSessionRepository runSessionRepository,
            RunChunkBodyCodec runChunkBodyCodec,
            RunRawPublisher runRawPublisher,
            RunRawRelayStatusService relayStatusService
    ) {
        this.runChunkRepository = runChunkRepository;
        this.runSessionRepository = runSessionRepository;
        this.runChunkBodyCodec = runChunkBodyCodec;
        this.runRawPublisher = runRawPublisher;
        this.relayStatusService = relayStatusService;
    }

    public void relayAfterCommit(Long runSessionId, UUID batchId) {
        Runnable relay = () -> relay(runSessionId, batchId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            relay.run();
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                relay.run();
            }
        });
    }

    public void relay(Long runSessionId, UUID batchId) {
        RunChunk chunk = runChunkRepository
                .findByRunSessionIdAndBatchId(runSessionId, batchId)
                .orElseThrow(() -> unavailable("저장된 러닝 배치를 찾을 수 없습니다."));
        if (chunk.getRelayedAt() != null) {
            return;
        }

        RunSession runSession = runSessionRepository
                .findById(runSessionId)
                .orElseThrow(() -> unavailable("러닝 세션을 찾을 수 없습니다."));
        byte[] compressedBody = chunk.getBody();
        if (compressedBody == null) {
            throw unavailable("릴레이할 러닝 원문이 없습니다.");
        }

        int sampleCount;
        try {
            sampleCount = Math.toIntExact(Math.addExact(
                    Math.subtractExact(chunk.getSeqTo(), chunk.getSeqFrom()),
                    1L
            ));
        } catch (ArithmeticException exception) {
            throw RunApiException.runRawUnavailable(exception);
        }
        if (sampleCount < 1) {
            throw unavailable("러닝 배치의 샘플 범위가 올바르지 않습니다.");
        }

        byte[] rawBody;
        try {
            rawBody = runChunkBodyCodec.decompress(compressedBody);
        } catch (RuntimeException exception) {
            throw RunApiException.runRawUnavailable(exception);
        }
        try {
            runRawPublisher.publish(
                    Objects.requireNonNull(runSession.getRunUuid()),
                    runSessionId,
                    Objects.requireNonNull(runSession.getUserId()),
                    batchId,
                    chunk.getSeqFrom(),
                    chunk.getSeqTo(),
                    sampleCount,
                    rawBody,
                    chunk.getReceivedAt()
            );
            relayStatusService.markRelayed(runSessionId, batchId);
        } catch (RunApiException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw RunApiException.runRawUnavailable(exception);
        }
    }

    private RunApiException unavailable(String message) {
        return RunApiException.runRawUnavailable(new IllegalStateException(message));
    }
}

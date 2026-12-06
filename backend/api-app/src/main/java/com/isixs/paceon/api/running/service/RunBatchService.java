package com.isixs.paceon.api.running.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.isixs.paceon.api.running.dto.RunBatchReceipt;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class RunBatchService {

    private final RunSessionRepository runSessionRepository;
    private final RunChunkRepository runChunkRepository;
    private final RunBatchParser runBatchParser;
    private final RunChunkBodyCodec runChunkBodyCodec;
    private final RunCompletionService runCompletionService;
    private final RunRawRelayService runRawRelayService;

    public RunBatchService(
            RunSessionRepository runSessionRepository,
            RunChunkRepository runChunkRepository,
            RunBatchParser runBatchParser,
            RunChunkBodyCodec runChunkBodyCodec,
            RunCompletionService runCompletionService,
            RunRawRelayService runRawRelayService
    ) {
        this.runSessionRepository = runSessionRepository;
        this.runChunkRepository = runChunkRepository;
        this.runBatchParser = runBatchParser;
        this.runChunkBodyCodec = runChunkBodyCodec;
        this.runCompletionService = runCompletionService;
        this.runRawRelayService = runRawRelayService;
    }

    @Transactional
    public RunBatchReceipt store(
            Integer userId,
            UUID runId,
            UUID batchId,
            byte[] rawBody
    ) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);
        Objects.requireNonNull(batchId);

        RunBatchParser.ParsedRunBatch batch = runBatchParser.parse(rawBody);
        validatePath(runId, batchId, batch);

        RunSession runSession = runSessionRepository
                .findOwnedByRunUuidForUpdate(runId, userId)
                .orElseThrow(RunApiException::runNotFound);

        Long runSessionId = Objects.requireNonNull(
                runSession.getId(),
                "영속화된 러닝 세션에 ID가 없습니다."
        );
        validateDeclaredStreamRange(runSession, batch);
        String bodyHash = sha256(rawBody);

        RunChunk existing = runChunkRepository
                .findByRunSessionIdAndBatchId(runSessionId, batch.batchId())
                .orElse(null);
        RunBatchReceipt receipt;
        boolean newChunkStored = false;
        boolean relayPending;
        if (existing != null) {
            receipt = resolveExisting(existing, bodyHash, batch);
            relayPending = existing.getRelayedAt() == null;
        } else {
            validateOverlappingSamples(runSessionId, batch);

            Instant receivedAt = Instant.now();
            byte[] compressedBody = runChunkBodyCodec.compress(rawBody);
            int inserted = runChunkRepository.insertIfAbsent(
                    runSessionId,
                    batch.batchId(),
                    batch.sequenceStart(),
                    batch.sequenceEnd(),
                    compressedBody,
                    bodyHash,
                    receivedAt
            );

            if (inserted == 1) {
                receipt = receipt(batch, false);
                newChunkStored = true;
                relayPending = true;
            } else {
                RunChunk concurrent = runChunkRepository
                        .findByRunSessionIdAndBatchId(runSessionId, batch.batchId())
                        .orElseThrow(() -> new IllegalStateException("충돌한 러닝 배치를 조회할 수 없습니다."));
                receipt = resolveExisting(concurrent, bodyHash, batch);
                relayPending = concurrent.getRelayedAt() == null;
            }
        }

        runSession.recordStartedAt(batch.firstCapturedAt());
        if (relayPending) {
            runRawRelayService.relayAfterCommit(runSessionId, batch.batchId());
        }
        if (newChunkStored) {
            runCompletionService.completeIfReady(runSession);
        }
        return receipt;
    }

    private void validatePath(
            UUID runId,
            UUID batchId,
            RunBatchParser.ParsedRunBatch batch
    ) {
        if (!runId.equals(batch.clientRunId())) {
            throw RunApiException.invalidBatch("경로 run_id와 본문 clientRunId가 일치하지 않습니다.");
        }
        if (!batchId.equals(batch.batchId())) {
            throw RunApiException.invalidBatch("경로 batch_id와 본문 batchId가 일치하지 않습니다.");
        }
    }

    private RunBatchReceipt resolveExisting(
            RunChunk existing,
            String bodyHash,
            RunBatchParser.ParsedRunBatch batch
    ) {
        if (!existing.getBodyHash().equals(bodyHash)) {
            throw RunApiException.batchConflict();
        }

        return receipt(batch, true);
    }

    private void validateOverlappingSamples(
            Long runSessionId,
            RunBatchParser.ParsedRunBatch batch
    ) {
        List<RunChunk> overlapping = runChunkRepository.findOverlapping(
                runSessionId,
                batch.sequenceStart(),
                batch.sequenceEnd()
        );

        for (RunChunk chunk : overlapping) {
            byte[] body = chunk.getBody();
            if (body == null) {
                throw RunApiException.sampleConflict();
            }

            Map<Long, JsonNode> storedSamples = runBatchParser
                    .parse(runChunkBodyCodec.decompress(body))
                    .samplesBySequence();

            for (Map.Entry<Long, JsonNode> sample : batch.samplesBySequence().entrySet()) {
                JsonNode stored = storedSamples.get(sample.getKey());
                if (stored != null && !stored.equals(sample.getValue())) {
                    throw RunApiException.sampleConflict();
                }
            }
        }
    }

    private void validateDeclaredStreamRange(
            RunSession runSession,
            RunBatchParser.ParsedRunBatch batch
    ) {
        if (runSession.getStreamEndReceivedAt() == null) {
            return;
        }
        Integer expectedSampleCount = runSession.getExpectedSampleCount();
        Long lastSequence = runSession.getLastSequence();
        if (expectedSampleCount == null || expectedSampleCount < 1 || lastSequence == null) {
            throw RunApiException.transferStateInconsistent();
        }

        long firstSequence;
        try {
            firstSequence = Math.addExact(
                    Math.subtractExact(lastSequence, expectedSampleCount.longValue()),
                    1L
            );
        } catch (ArithmeticException exception) {
            throw RunApiException.transferStateInconsistent();
        }
        if (firstSequence < 0) {
            throw RunApiException.transferStateInconsistent();
        }
        if (batch.sequenceStart() < firstSequence || batch.sequenceEnd() > lastSequence) {
            throw RunApiException.invalidBatch("종료 선언의 샘플 순번 범위를 벗어난 배치입니다.");
        }
    }

    private RunBatchReceipt receipt(
            RunBatchParser.ParsedRunBatch batch,
            boolean duplicate
    ) {
        return new RunBatchReceipt(
                batch.clientRunId(),
                batch.batchId(),
                batch.sequenceStart(),
                batch.sequenceEnd(),
                batch.sampleCount(),
                true,
                duplicate
        );
    }

    private String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }

}

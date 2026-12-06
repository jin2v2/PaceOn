package com.isixs.paceon.api.running.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.dto.RunBatchReceipt;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RunBatchServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private RunChunkRepository runChunkRepository;

    @Mock
    private RunSession runSession;

    @Mock
    private RunCompletionService runCompletionService;

    @Mock
    private RunRawRelayService runRawRelayService;

    private RunBatchService runBatchService;

    @BeforeEach
    void setUp() {
        runBatchService = new RunBatchService(
                runSessionRepository,
                runChunkRepository,
                new RunBatchParser(new ObjectMapper()),
                new RunChunkBodyCodec(),
                runCompletionService,
                runRawRelayService
        );
    }

    @Test
    void storesRawBatchAsGzipAndReturnsCreatedReceipt() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = validBatch(runId, batchId, 10, "ACTIVE");
        givenOwnedRun(runId);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId))
                .willReturn(Optional.empty());
        given(runChunkRepository.findOverlapping(9001L, 10L, 10L)).willReturn(List.of());
        given(runChunkRepository.insertIfAbsent(
                eq(9001L),
                eq(batchId),
                eq(10L),
                eq(10L),
                any(byte[].class),
                any(String.class),
                any(Instant.class)
        )).willReturn(1);

        RunBatchReceipt receipt = runBatchService.store(1, runId, batchId, rawBody);

        assertThat(receipt.clientRunId()).isEqualTo(runId);
        assertThat(receipt.batchId()).isEqualTo(batchId);
        assertThat(receipt.durablyStored()).isTrue();
        assertThat(receipt.duplicate()).isFalse();

        ArgumentCaptor<byte[]> bodyCaptor = ArgumentCaptor.forClass(byte[].class);
        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(runChunkRepository).insertIfAbsent(
                eq(9001L),
                eq(batchId),
                eq(10L),
                eq(10L),
                bodyCaptor.capture(),
                hashCaptor.capture(),
                any(Instant.class)
        );
        assertThat(gunzip(bodyCaptor.getValue())).isEqualTo(rawBody);
        assertThat(hashCaptor.getValue()).isEqualTo(sha256(rawBody));
        verify(runSession).recordStartedAt(Instant.parse("2026-09-16T01:00:00Z"));
        verify(runRawRelayService).relayAfterCommit(9001L, batchId);
        verify(runCompletionService).completeIfReady(runSession);
    }

    @Test
    void returnsDuplicateForSameBatchAndSameRawBody() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = validBatch(runId, batchId, 10, "ACTIVE");
        givenOwnedRun(runId);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId)).willReturn(Optional.of(
                storedChunk(batchId, rawBody, 10)
        ));

        RunBatchReceipt receipt = runBatchService.store(1, runId, batchId, rawBody);

        assertThat(receipt.duplicate()).isTrue();
        verify(runRawRelayService).relayAfterCommit(9001L, batchId);
        verify(runCompletionService, never()).completeIfReady(runSession);
        verify(runChunkRepository, never()).insertIfAbsent(
                anyLong(),
                any(UUID.class),
                anyLong(),
                anyLong(),
                any(byte[].class),
                anyString(),
                any(Instant.class)
        );
    }

    @Test
    void doesNotRelayDuplicateBatchAlreadyAcknowledgedByKafka() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = validBatch(runId, batchId, 10, "ACTIVE");
        RunChunk relayed = org.mockito.Mockito.mock(RunChunk.class);
        givenOwnedRun(runId);
        given(relayed.getBodyHash()).willReturn(sha256(rawBody));
        given(relayed.getRelayedAt()).willReturn(Instant.parse("2026-09-17T03:01:00Z"));
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId))
                .willReturn(Optional.of(relayed));

        RunBatchReceipt receipt = runBatchService.store(1, runId, batchId, rawBody);

        assertThat(receipt.duplicate()).isTrue();
        verify(runRawRelayService, never()).relayAfterCommit(anyLong(), any(UUID.class));
    }

    @Test
    void rejectsLateBatchOutsideDeclaredStreamRange() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = validBatch(runId, batchId, 11, "ACTIVE");
        givenOwnedRun(runId);
        given(runSession.getStreamEndReceivedAt())
                .willReturn(Instant.parse("2026-09-17T03:00:00Z"));
        given(runSession.getExpectedSampleCount()).willReturn(10);
        given(runSession.getLastSequence()).willReturn(10L);

        assertThatThrownBy(() -> runBatchService.store(1, runId, batchId, rawBody))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );

        verify(runChunkRepository, never()).insertIfAbsent(
                anyLong(),
                any(UUID.class),
                anyLong(),
                anyLong(),
                any(byte[].class),
                anyString(),
                any(Instant.class)
        );
    }

    @Test
    void rejectsSameBatchIdWithDifferentRawBody() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] original = validBatch(runId, batchId, 10, "ACTIVE");
        byte[] changed = validBatch(runId, batchId, 10, "PAUSED");
        givenOwnedRun(runId);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId)).willReturn(Optional.of(
                storedChunk(batchId, original, 10)
        ));

        assertThatThrownBy(() -> runBatchService.store(1, runId, batchId, changed))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("BATCH_CONFLICT")
                );
    }

    @Test
    void rejectsDifferentSampleAtOverlappingSequence() {
        UUID runId = UUID.randomUUID();
        UUID storedBatchId = UUID.randomUUID();
        UUID newBatchId = UUID.randomUUID();
        byte[] storedBody = validBatch(runId, storedBatchId, 10, "ACTIVE");
        byte[] newBody = validBatch(runId, newBatchId, 10, "PAUSED");
        givenOwnedRun(runId);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, newBatchId))
                .willReturn(Optional.empty());
        given(runChunkRepository.findOverlapping(9001L, 10L, 10L)).willReturn(List.of(
                storedChunk(storedBatchId, storedBody, 10)
        ));

        assertThatThrownBy(() -> runBatchService.store(1, runId, newBatchId, newBody))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("SAMPLE_CONFLICT")
                );
    }

    @Test
    void allowsSameSampleAtOverlappingSequence() {
        UUID runId = UUID.randomUUID();
        UUID storedBatchId = UUID.randomUUID();
        UUID newBatchId = UUID.randomUUID();
        byte[] storedBody = validBatch(runId, storedBatchId, 10, "ACTIVE");
        byte[] newBody = validBatch(runId, newBatchId, 10, "ACTIVE");
        givenOwnedRun(runId);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, newBatchId))
                .willReturn(Optional.empty());
        given(runChunkRepository.findOverlapping(9001L, 10L, 10L)).willReturn(List.of(
                storedChunk(storedBatchId, storedBody, 10)
        ));
        given(runChunkRepository.insertIfAbsent(
                eq(9001L),
                eq(newBatchId),
                eq(10L),
                eq(10L),
                any(byte[].class),
                any(String.class),
                any(Instant.class)
        )).willReturn(1);

        RunBatchReceipt receipt = runBatchService.store(1, runId, newBatchId, newBody);

        assertThat(receipt.duplicate()).isFalse();
    }

    @Test
    void rejectsPathAndBodyRunIdMismatch() {
        UUID pathRunId = UUID.randomUUID();
        UUID bodyRunId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = validBatch(bodyRunId, batchId, 10, "ACTIVE");

        assertThatThrownBy(() -> runBatchService.store(1, pathRunId, batchId, rawBody))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );

        verify(runSessionRepository, never()).findOwnedByRunUuidForUpdate(
                any(UUID.class),
                any(Integer.class)
        );
    }

    @Test
    void rejectsNonContiguousSamples() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = ("""
                {
                  "type":"RUN_METRICS_BATCH",
                  "schemaVersion":2,
                  "batchId":"%s",
                  "clientRunId":"%s",
                  "sequenceStart":10,
                  "sequenceEnd":12,
                  "sampleCount":2,
                  "samples":[%s,%s]
                }
                """).formatted(
                batchId,
                runId,
                sample(10, "ACTIVE"),
                sample(12, "ACTIVE")
        ).getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> runBatchService.store(1, runId, batchId, rawBody))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );
    }

    @Test
    void rejectsBatchForUnknownOrOtherUsersRun() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = validBatch(runId, batchId, 10, "ACTIVE");
        given(runSessionRepository.findOwnedByRunUuidForUpdate(runId, 1))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> runBatchService.store(1, runId, batchId, rawBody))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RUN_NOT_FOUND")
                );
    }

    @Test
    void resolvesConcurrentSameBodyInsertAsDuplicate() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = validBatch(runId, batchId, 10, "ACTIVE");
        RunChunk stored = storedChunk(batchId, rawBody, 10);
        givenOwnedRun(runId);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId))
                .willReturn(Optional.empty())
                .willReturn(Optional.of(stored));
        given(runChunkRepository.findOverlapping(9001L, 10L, 10L)).willReturn(List.of());
        given(runChunkRepository.insertIfAbsent(
                eq(9001L),
                eq(batchId),
                eq(10L),
                eq(10L),
                any(byte[].class),
                any(String.class),
                any(Instant.class)
        )).willReturn(0);

        RunBatchReceipt receipt = runBatchService.store(1, runId, batchId, rawBody);

        assertThat(receipt.duplicate()).isTrue();
    }

    private void givenOwnedRun(UUID runId) {
        given(runSessionRepository.findOwnedByRunUuidForUpdate(runId, 1))
                .willReturn(Optional.of(runSession));
        given(runSession.getId()).willReturn(9001L);
    }

    private RunChunk storedChunk(UUID batchId, byte[] rawBody, long sequence) {
        return RunChunk.create(
                9001L,
                batchId,
                sequence,
                sequence,
                gzip(rawBody),
                sha256(rawBody),
                Instant.parse("2026-09-16T01:00:00Z")
        );
    }

    private byte[] validBatch(UUID runId, UUID batchId, long sequence, String state) {
        return ("""
                {
                  "type":"RUN_METRICS_BATCH",
                  "schemaVersion":2,
                  "batchId":"%s",
                  "clientRunId":"%s",
                  "sequenceStart":%d,
                  "sequenceEnd":%d,
                  "sampleCount":1,
                  "samples":[%s]
                }
                """).formatted(
                batchId,
                runId,
                sequence,
                sequence,
                sample(sequence, state)
        ).getBytes(StandardCharsets.UTF_8);
    }

    private String sample(long sequence, String state) {
        return """
                {
                  "seq":%d,
                  "capturedAt":"2026-09-16T01:00:00Z",
                  "heartRate":null,
                  "pace":null,
                  "speed":null,
                  "distance":null,
                  "location":null,
                  "state":"%s"
                }
                """.formatted(sequence, state);
    }

    private byte[] gzip(byte[] body) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
                gzip.write(body);
            }
            return output.toByteArray();
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private byte[] gunzip(byte[] body) throws Exception {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return gzip.readAllBytes();
        }
    }

    private String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}

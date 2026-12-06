package com.isixs.paceon.api.running.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.dto.RunTransferStatus;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunEndedPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RunCompletionServiceTest {

    @Mock
    private RunTransferStatusService runTransferStatusService;

    @Mock
    private RunChunkRepository runChunkRepository;

    @Mock
    private RunEndedPublisher runEndedPublisher;

    @Mock
    private RunSession runSession;

    private RunChunkBodyCodec codec;
    private RunCompletionService service;

    @BeforeEach
    void setUp() {
        codec = new RunChunkBodyCodec();
        service = new RunCompletionService(
                runTransferStatusService,
                runChunkRepository,
                new RunBatchParser(new ObjectMapper()),
                codec,
                runEndedPublisher
        );
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void doesNotCompleteWhileSamplesAreMissing() {
        RunTransferStatusData status = new RunTransferStatusData(
                UUID.randomUUID(),
                true,
                3,
                3L,
                2,
                List.of(),
                RunTransferStatus.WAITING_FOR_SAMPLES
        );

        boolean completed = service.completeIfReady(runSession, status);

        assertThat(completed).isFalse();
        verify(runSession, never()).markEnded(org.mockito.ArgumentMatchers.any());
        verify(runEndedPublisher, never()).publishStreamComplete(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt()
        );
    }

    @Test
    void storesLastSampleTimeAndPublishesOnlyAfterCommit() {
        UUID runId = UUID.randomUUID();
        Instant endedAt = Instant.parse("2026-09-17T03:00:03Z");
        RunTransferStatusData status = new RunTransferStatusData(
                runId,
                true,
                3,
                3L,
                3,
                List.of(),
                RunTransferStatus.COMPLETE
        );
        given(runSession.getId()).willReturn(9001L);
        given(runSession.getLastSequence()).willReturn(3L);
        given(runSession.getEndedAt()).willReturn(null);
        given(runSession.getRunUuid()).willReturn(runId);
        given(runSession.getUserId()).willReturn(15);
        given(runSession.getExpectedSampleCount()).willReturn(3);
        given(runChunkRepository.findOverlapping(9001L, 3L, 3L))
                .willReturn(List.of(chunk(runId, endedAt)));
        TransactionSynchronizationManager.initSynchronization();

        boolean completed = service.completeIfReady(runSession, status);

        assertThat(completed).isTrue();
        verify(runSession).markEnded(endedAt);
        verify(runEndedPublisher, never()).publishStreamComplete(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt()
        );

        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
        verify(runEndedPublisher).publishStreamComplete(
                runId,
                9001L,
                15,
                endedAt,
                3L,
                3
        );
    }

    @Test
    void republishesUsingStoredEndTimeWithoutReadingArchivedBody() {
        UUID runId = UUID.randomUUID();
        Instant endedAt = Instant.parse("2026-09-17T03:00:03Z");
        RunTransferStatusData status = new RunTransferStatusData(
                runId,
                true,
                3,
                3L,
                3,
                List.of(),
                RunTransferStatus.COMPLETE
        );
        given(runSession.getId()).willReturn(9001L);
        given(runSession.getLastSequence()).willReturn(3L);
        given(runSession.getEndedAt()).willReturn(endedAt);
        given(runSession.getRunUuid()).willReturn(runId);
        given(runSession.getUserId()).willReturn(15);
        given(runSession.getExpectedSampleCount()).willReturn(3);

        boolean completed = service.completeIfReady(runSession, status);

        assertThat(completed).isTrue();
        verify(runChunkRepository, never()).findOverlapping(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()
        );
        verify(runSession).markEnded(endedAt);
        verify(runEndedPublisher).publishStreamComplete(
                runId,
                9001L,
                15,
                endedAt,
                3L,
                3
        );
    }

    private RunChunk chunk(UUID runId, Instant capturedAt) {
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = ("""
                {
                  "type":"RUN_METRICS_BATCH",
                  "schemaVersion":2,
                  "batchId":"%s",
                  "clientRunId":"%s",
                  "sequenceStart":3,
                  "sequenceEnd":3,
                  "sampleCount":1,
                  "samples":[{
                    "seq":3,
                    "capturedAt":"%s",
                    "heartRate":null,
                    "pace":null,
                    "speed":null,
                    "distance":null,
                    "location":null,
                    "state":"ACTIVE"
                  }]
                }
                """).formatted(batchId, runId, capturedAt)
                .getBytes(StandardCharsets.UTF_8);
        return RunChunk.create(
                9001L,
                batchId,
                3L,
                3L,
                codec.compress(rawBody),
                "a".repeat(64),
                Instant.parse("2026-09-17T03:00:04Z")
        );
    }
}

package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunRawPublisher;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunRawRelayServiceTest {

    @Mock
    private RunChunkRepository runChunkRepository;

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private RunRawPublisher runRawPublisher;

    @Mock
    private RunRawRelayStatusService relayStatusService;

    private RunChunkBodyCodec codec;
    private RunRawRelayService service;

    @BeforeEach
    void setUp() {
        codec = new RunChunkBodyCodec();
        service = new RunRawRelayService(
                runChunkRepository,
                runSessionRepository,
                codec,
                runRawPublisher,
                relayStatusService
        );
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void relaysOnlyAfterDatabaseCommit() {
        UUID batchId = UUID.randomUUID();
        TransactionSynchronizationManager.initSynchronization();

        service.relayAfterCommit(9001L, batchId);

        verifyNoInteractions(runChunkRepository, runRawPublisher, relayStatusService);
        assertThat(TransactionSynchronizationManager.getSynchronizations()).hasSize(1);
    }

    @Test
    void publishesStoredRawBodyAndMarksChunkAfterAcknowledgement() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        Instant receivedAt = Instant.parse("2026-09-17T03:00:04Z");
        byte[] rawBody = "{\"schemaVersion\":2}".getBytes(StandardCharsets.UTF_8);
        RunChunk chunk = RunChunk.create(
                9001L,
                batchId,
                179L,
                180L,
                codec.compress(rawBody),
                "a".repeat(64),
                receivedAt
        );
        RunSession session = org.mockito.Mockito.mock(RunSession.class);
        given(session.getRunUuid()).willReturn(runId);
        given(session.getUserId()).willReturn(15);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId))
                .willReturn(Optional.of(chunk));
        given(runSessionRepository.findById(9001L)).willReturn(Optional.of(session));

        service.relay(9001L, batchId);

        verify(runRawPublisher).publish(
                runId,
                9001L,
                15,
                batchId,
                179L,
                180L,
                2,
                rawBody,
                receivedAt
        );
        verify(relayStatusService).markRelayed(9001L, batchId);
    }

    @Test
    void doesNotMarkRelayedWhenPublishFails() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBody = "{\"schemaVersion\":2}".getBytes(StandardCharsets.UTF_8);
        RunChunk chunk = RunChunk.create(
                9001L,
                batchId,
                1L,
                1L,
                codec.compress(rawBody),
                "a".repeat(64),
                Instant.parse("2026-09-17T03:00:04Z")
        );
        RunSession session = org.mockito.Mockito.mock(RunSession.class);
        given(session.getRunUuid()).willReturn(runId);
        given(session.getUserId()).willReturn(15);
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId))
                .willReturn(Optional.of(chunk));
        given(runSessionRepository.findById(9001L)).willReturn(Optional.of(session));
        org.mockito.Mockito.doThrow(new IllegalStateException("broker unavailable"))
                .when(runRawPublisher).publish(
                        eq(runId),
                        eq(9001L),
                        eq(15),
                        eq(batchId),
                        eq(1L),
                        eq(1L),
                        eq(1),
                        any(byte[].class),
                        any(Instant.class)
                );

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.relay(9001L, batchId))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RUN_RAW_UNAVAILABLE")
                );

        verify(relayStatusService, never()).markRelayed(any(), any());
    }

    @Test
    void skipsChunkAlreadyMarkedAsRelayed() {
        UUID batchId = UUID.randomUUID();
        RunChunk chunk = org.mockito.Mockito.mock(RunChunk.class);
        given(chunk.getRelayedAt()).willReturn(Instant.parse("2026-09-17T03:01:00Z"));
        given(runChunkRepository.findByRunSessionIdAndBatchId(9001L, batchId))
                .willReturn(Optional.of(chunk));

        service.relay(9001L, batchId);

        verifyNoInteractions(runSessionRepository, runRawPublisher, relayStatusService);
    }
}

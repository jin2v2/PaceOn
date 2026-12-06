package com.isixs.paceon.api.running.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.dto.RunStreamEndRequest;
import com.isixs.paceon.api.running.dto.RunTransferStatus;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.entity.RunChunk;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunEndedPublisher;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

@DataJpaTest
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({
        RunStreamEndService.class,
        RunCompletionService.class,
        RunTransferStatusService.class,
        RunBatchParser.class,
        RunChunkBodyCodec.class,
        RunStreamCompletionIntegrationTest.Configuration.class
})
class RunStreamCompletionIntegrationTest {

    @Autowired
    private RunSessionRepository runSessionRepository;

    @Autowired
    private RunChunkRepository runChunkRepository;

    @Autowired
    private RunStreamEndService runStreamEndService;

    @Autowired
    private RunEndedPublisher runEndedPublisher;

    @Autowired
    private RunCompletionService runCompletionService;

    @Autowired
    private RunChunkBodyCodec runChunkBodyCodec;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void resetPublisher() {
        reset(runEndedPublisher);
    }

    @Test
    void lateBatchCompletesEndedSessionAndPublishesAfterCommit() {
        UUID runId = UUID.randomUUID();
        RunSession session = runSessionRepository.saveAndFlush(RunSession.create(
                15,
                null,
                runId,
                RunType.TEST_6MIN,
                Instant.parse("2026-09-17T02:59:00Z")
        ));
        session.recordStartedAt(Instant.parse("2026-09-17T03:00:00Z"));
        runSessionRepository.saveAndFlush(session);

        UUID firstBatchId = UUID.randomUUID();
        runChunkRepository.saveAndFlush(chunk(session.getId(), firstBatchId, 0, 1, batch(
                runId,
                firstBatchId,
                0,
                "2026-09-17T03:00:00Z",
                "2026-09-17T03:00:01Z"
        )));
        var waiting = runStreamEndService.end(15, runId, new RunStreamEndRequest(
                "RUN_METRICS_STREAM_ENDED",
                2,
                runId,
                3,
                2L
        ));

        assertThat(waiting.data().transferStatus())
                .isEqualTo(RunTransferStatus.WAITING_FOR_SAMPLES);
        verify(runEndedPublisher, never()).publishStreamComplete(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt()
        );

        UUID lateBatchId = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            RunSession locked = runSessionRepository
                    .findOwnedByRunUuidForUpdate(runId, 15)
                    .orElseThrow();
            runChunkRepository.saveAndFlush(chunk(
                    session.getId(),
                    lateBatchId,
                    2,
                    2,
                    batch(
                            runId,
                            lateBatchId,
                            2,
                            "2026-09-17T03:00:02Z"
                    )
            ));
            runCompletionService.completeIfReady(locked);
        });

        RunSession completed = runSessionRepository.findById(session.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(RunStatus.ENDED);
        assertThat(completed.getStartedAt()).isEqualTo(Instant.parse("2026-09-17T03:00:00Z"));
        assertThat(completed.getEndedAt()).isEqualTo(Instant.parse("2026-09-17T03:00:02Z"));
        verify(runEndedPublisher).publishStreamComplete(
                runId,
                session.getId(),
                15,
                Instant.parse("2026-09-17T03:00:02Z"),
                2L,
                3
        );
    }

    private RunChunk chunk(
            Long runSessionId,
            UUID batchId,
            long sequenceStart,
            long sequenceEnd,
            byte[] rawBody
    ) {
        return RunChunk.create(
                runSessionId,
                batchId,
                sequenceStart,
                sequenceEnd,
                runChunkBodyCodec.compress(rawBody),
                "a".repeat(64),
                Instant.parse("2026-09-17T03:00:04Z")
        );
    }

    private byte[] batch(
            UUID runId,
            UUID batchId,
            long sequenceStart,
            String... capturedAt
    ) {
        StringBuilder samples = new StringBuilder();
        for (int index = 0; index < capturedAt.length; index++) {
            if (index > 0) {
                samples.append(',');
            }
            samples.append(("""
                    {
                      "seq":%d,
                      "capturedAt":"%s",
                      "heartRate":null,
                      "pace":null,
                      "speed":null,
                      "distance":null,
                      "location":null,
                      "state":"ACTIVE"
                    }
                    """).formatted(sequenceStart + index, capturedAt[index]));
        }
        long sequenceEnd = sequenceStart + capturedAt.length - 1;
        return (("""
                {
                  "type":"RUN_METRICS_BATCH",
                  "schemaVersion":2,
                  "batchId":"%s",
                  "clientRunId":"%s",
                  "sequenceStart":%d,
                  "sequenceEnd":%d,
                  "sampleCount":%d,
                  "samples":[%s]
                }
                """).formatted(
                batchId,
                runId,
                sequenceStart,
                sequenceEnd,
                capturedAt.length,
                samples
        )).getBytes(StandardCharsets.UTF_8);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        RunEndedPublisher runEndedPublisher() {
            return mock(RunEndedPublisher.class);
        }
    }
}

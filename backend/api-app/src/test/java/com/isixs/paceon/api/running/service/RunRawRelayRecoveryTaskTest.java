package com.isixs.paceon.api.running.service;

import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunChunkRelayCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunRawRelayRecoveryTaskTest {

    @Mock
    private RunChunkRepository runChunkRepository;

    @Mock
    private RunRawRelayService runRawRelayService;

    private RunRawRelayRecoveryTask task;

    @BeforeEach
    void setUp() {
        task = new RunRawRelayRecoveryTask(
                runChunkRepository,
                runRawRelayService,
                action -> {
                    action.run();
                    return true;
                },
                Duration.ofSeconds(10),
                2
        );
    }

    @Test
    void relaysPendingChunksAndContinuesAfterOneFailure() {
        RunChunkRelayCandidate first = candidate(9001L);
        RunChunkRelayCandidate second = candidate(9002L);
        given(runChunkRepository.findPendingRelayCandidates(
                        any(Instant.class),
                        any(Pageable.class)
                )).willReturn(List.of(first, second));
        Long firstSessionId = first.getRunSessionId();
        UUID firstBatchId = first.getBatchId();
        willThrow(new IllegalStateException("broker unavailable"))
                .given(runRawRelayService).relay(firstSessionId, firstBatchId);

        task.relayPendingChunks();

        verify(runRawRelayService).relay(second.getRunSessionId(), second.getBatchId());
    }

    @Test
    void rotatesPagesSoPoisonChunksCannotStarveLaterChunks() {
        RunChunkRelayCandidate poison = candidate(9001L);
        RunChunkRelayCandidate filler = candidate(9002L);
        RunChunkRelayCandidate later = candidate(9003L);
        given(runChunkRepository.findPendingRelayCandidates(
                        any(Instant.class),
                        org.mockito.ArgumentMatchers.argThat(pageable -> pageable.getPageNumber() == 0)
                )).willReturn(List.of(poison, filler));
        given(runChunkRepository.findPendingRelayCandidates(
                        any(Instant.class),
                        org.mockito.ArgumentMatchers.argThat(pageable -> pageable.getPageNumber() == 1)
                )).willReturn(List.of(later));

        task.relayPendingChunks();
        task.relayPendingChunks();

        verify(runRawRelayService).relay(later.getRunSessionId(), later.getBatchId());
    }

    @Test
    void skipsScanWhenAnotherInstanceOwnsRecoveryLock() {
        RunRawRelayRecoveryTask lockedTask = new RunRawRelayRecoveryTask(
                runChunkRepository,
                runRawRelayService,
                action -> false,
                Duration.ofSeconds(10),
                100
        );

        lockedTask.relayPendingChunks();

        verifyNoInteractions(runChunkRepository, runRawRelayService);
    }

    private RunChunkRelayCandidate candidate(Long runSessionId) {
        RunChunkRelayCandidate candidate = org.mockito.Mockito.mock(RunChunkRelayCandidate.class);
        org.mockito.Mockito.lenient().when(candidate.getRunSessionId()).thenReturn(runSessionId);
        org.mockito.Mockito.lenient().when(candidate.getBatchId()).thenReturn(UUID.randomUUID());
        return candidate;
    }
}

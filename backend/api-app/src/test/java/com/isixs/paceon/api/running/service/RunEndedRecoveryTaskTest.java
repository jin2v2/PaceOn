package com.isixs.paceon.api.running.service;

import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunEndedPublisher;
import com.isixs.paceon.domain.running.repository.RunResultReader;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunEndedRecoveryTaskTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private RunResultReader runResultReader;

    @Mock
    private RunEndedPublisher runEndedPublisher;

    private RunEndedRecoveryTask task;

    @BeforeEach
    void setUp() {
        task = new RunEndedRecoveryTask(
                runSessionRepository,
                runResultReader,
                runEndedPublisher,
                action -> {
                    action.run();
                    return true;
                },
                Duration.ofMinutes(1),
                Duration.ofHours(24),
                100
        );
    }

    @Test
    void republishesOnlyEndedSessionsWithoutResult() {
        RunSession missing = session(9001L, 15);
        RunSession completed = session(9002L, 16);
        given(runSessionRepository.findRecoverableEndedSessions(
                eq(RunStatus.ENDED),
                any(Instant.class),
                any(Instant.class),
                eq(0L),
                any(Pageable.class)
        )).willReturn(List.of(missing, completed));
        given(runResultReader.existsByRunSessionId(9001L)).willReturn(false);
        given(runResultReader.existsByRunSessionId(9002L)).willReturn(true);

        task.republishMissingResults();

        verify(runEndedPublisher).publishStreamComplete(
                missing.getRunUuid(),
                9001L,
                15,
                missing.getEndedAt(),
                99L,
                100
        );
        verify(runEndedPublisher, never()).publishStreamComplete(
                completed.getRunUuid(),
                9002L,
                16,
                completed.getEndedAt(),
                99L,
                100
        );
    }

    @Test
    void continuesWithNextSessionWhenOnePublishFails() {
        RunSession first = session(9001L, 15);
        RunSession second = session(9002L, 16);
        given(runSessionRepository.findRecoverableEndedSessions(
                eq(RunStatus.ENDED),
                any(Instant.class),
                any(Instant.class),
                eq(0L),
                any(Pageable.class)
        )).willReturn(List.of(first, second));
        given(runResultReader.existsByRunSessionId(any())).willReturn(false);
        UUID firstRunId = first.getRunUuid();
        Instant firstEndedAt = first.getEndedAt();
        willThrow(new IllegalStateException("broker unavailable"))
                .given(runEndedPublisher).publishStreamComplete(
                firstRunId,
                9001L,
                15,
                firstEndedAt,
                99L,
                100
        );

        task.republishMissingResults();

        verify(runEndedPublisher).publishStreamComplete(
                second.getRunUuid(),
                9002L,
                16,
                second.getEndedAt(),
                99L,
                100
        );
    }

    @Test
    void advancesCursorSoAnOldPoisonSessionCannotStarveNewerSessions() {
        RunSession oldSession = session(9001L, 15);
        RunSession newerSession = session(9002L, 16);
        given(runSessionRepository.findRecoverableEndedSessions(
                eq(RunStatus.ENDED),
                any(Instant.class),
                any(Instant.class),
                eq(0L),
                any(Pageable.class)
        )).willReturn(List.of(oldSession));
        given(runSessionRepository.findRecoverableEndedSessions(
                eq(RunStatus.ENDED),
                any(Instant.class),
                any(Instant.class),
                eq(9001L),
                any(Pageable.class)
        )).willReturn(List.of(newerSession));
        given(runResultReader.existsByRunSessionId(any())).willReturn(false);

        task.republishMissingResults();
        task.republishMissingResults();

        verify(runEndedPublisher).publishStreamComplete(
                newerSession.getRunUuid(),
                9002L,
                16,
                newerSession.getEndedAt(),
                99L,
                100
        );
    }

    @Test
    void skipsDatabaseScanWhenAnotherInstanceOwnsRecoveryLock() {
        RunEndedRecoveryTask lockedTask = new RunEndedRecoveryTask(
                runSessionRepository,
                runResultReader,
                runEndedPublisher,
                action -> false,
                Duration.ofMinutes(1),
                Duration.ofHours(24),
                100
        );

        lockedTask.republishMissingResults();

        verifyNoInteractions(runSessionRepository, runResultReader, runEndedPublisher);
    }

    private RunSession session(Long id, Integer userId) {
        RunSession session = org.mockito.Mockito.mock(RunSession.class);
        Instant endedAt = Instant.parse("2026-09-17T03:00:03Z");
        given(session.getId()).willReturn(id);
        lenient().when(session.getRunUuid()).thenReturn(UUID.randomUUID());
        lenient().when(session.getUserId()).thenReturn(userId);
        lenient().when(session.getEndedAt()).thenReturn(endedAt);
        lenient().when(session.getLastSequence()).thenReturn(99L);
        lenient().when(session.getExpectedSampleCount()).thenReturn(100);
        return session;
    }
}

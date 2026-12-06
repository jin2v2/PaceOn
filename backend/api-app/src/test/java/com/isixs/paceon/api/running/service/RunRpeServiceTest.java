package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.RunRpeData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunReprocessPublisher;
import com.isixs.paceon.domain.running.repository.RunResultReader;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RpeRegistrationResult;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RunRpeServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private RunResultReader runResultReader;

    @Mock
    private RunReprocessPublisher runReprocessPublisher;

    @Mock
    private RunSession runSession;

    private RunRpeService service;

    @BeforeEach
    void setUp() {
        service = new RunRpeService(
                runSessionRepository,
                runResultReader,
                runReprocessPublisher
        );
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void storesFirstRpeWithoutReprocessingWhenResultDoesNotExist() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(runSession.registerRpe((short) 6)).willReturn(RpeRegistrationResult.STORED);

        RunRpeData result = service.store(1, runId, (short) 6);

        verify(runSessionRepository).saveAndFlush(runSession);
        verify(runReprocessPublisher, never()).publishRpeArrived(any(), any(), any(), any());
        assertThat(result.rpeCr10()).isEqualTo((short) 6);
        assertThat(result.reprocessing()).isFalse();
    }

    @Test
    void publishesReprocessWhenResultAlreadyExists() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(runSession.registerRpe((short) 7)).willReturn(RpeRegistrationResult.STORED);
        given(runResultReader.existsByRunSessionId(9001L)).willReturn(true);
        TransactionSynchronizationManager.initSynchronization();

        RunRpeData result = service.store(1, runId, (short) 7);

        verify(runReprocessPublisher, never()).publishRpeArrived(any(), any(), any(), any());
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
        verify(runReprocessPublisher).publishRpeArrived(
                org.mockito.ArgumentMatchers.eq(runId),
                org.mockito.ArgumentMatchers.eq(9001L),
                org.mockito.ArgumentMatchers.eq(1),
                any(Instant.class)
        );
        assertThat(result.reprocessing()).isTrue();
    }

    @Test
    void acceptsSameRpeWithoutUpdatingItAgain() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(runSession.registerRpe((short) 5)).willReturn(RpeRegistrationResult.UNCHANGED);
        given(runResultReader.existsByRunSessionId(9001L)).willReturn(true);

        RunRpeData result = service.store(1, runId, (short) 5);

        verify(runSessionRepository, never()).saveAndFlush(runSession);
        verify(runReprocessPublisher).publishRpeArrived(
                org.mockito.ArgumentMatchers.eq(runId),
                org.mockito.ArgumentMatchers.eq(9001L),
                org.mockito.ArgumentMatchers.eq(1),
                any(Instant.class)
        );
        assertThat(result.rpeCr10()).isEqualTo((short) 5);
        assertThat(result.reprocessing()).isTrue();
    }

    @Test
    void rejectsDifferentRpeAfterFirstValue() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(runSession.registerRpe((short) 8)).willReturn(RpeRegistrationResult.CONFLICT);

        assertThatThrownBy(() -> service.store(1, runId, (short) 8))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RPE_CONFLICT")
                );

        verify(runResultReader, never()).existsByRunSessionId(any());
    }

    @Test
    void rejectsUnknownOrOtherUsersRun() {
        UUID runId = UUID.randomUUID();
        given(runSessionRepository.findOwnedByRunUuidForUpdate(runId, 1))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.store(1, runId, (short) 4))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RUN_NOT_FOUND")
                );
    }

    @Test
    void runSessionKeepsFirstRpeValue() {
        RunSession session = RunSession.create(
                1,
                null,
                UUID.randomUUID(),
                RunType.TEST_EASY20,
                Instant.parse("2026-09-17T01:00:00Z")
        );

        assertThat(session.registerRpe((short) 6)).isEqualTo(RpeRegistrationResult.STORED);
        assertThat(session.registerRpe((short) 6)).isEqualTo(RpeRegistrationResult.UNCHANGED);
        assertThat(session.registerRpe((short) 7)).isEqualTo(RpeRegistrationResult.CONFLICT);
        assertThat(session.getRpeCr10()).isEqualTo((short) 6);
    }

    private void givenOwnedRun(UUID runId) {
        given(runSessionRepository.findOwnedByRunUuidForUpdate(runId, 1))
                .willReturn(Optional.of(runSession));
        given(runSession.getId()).willReturn(9001L);
    }
}

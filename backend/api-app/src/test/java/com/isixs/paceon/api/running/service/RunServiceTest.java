package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.RunCreateRequest;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.PrescriptionReader;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RunServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private PrescriptionReader prescriptionReader;

    private RunService runService;

    @BeforeEach
    void setUp() {
        runService = new RunService(runSessionRepository, prescriptionReader);
    }

    @Test
    void createsFirstTestRun() {
        UUID runId = UUID.randomUUID();
        RunCreateRequest request = new RunCreateRequest(runId, RunType.TEST_EASY20, null);
        given(runSessionRepository.saveAndFlush(any(RunSession.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        RunSession created = runService.create(1, request);

        assertThat(created.getRunUuid()).isEqualTo(runId);
        assertThat(created.getUserId()).isEqualTo(1);
        assertThat(created.getStatus()).isEqualTo(RunStatus.CREATED);
        assertThat(created.getStartedAt()).isNull();
        assertThat(created.getCreatedAt()).isNotNull();
    }

    @Test
    void rejectsDuplicateRunId() {
        UUID runId = UUID.randomUUID();
        given(runSessionRepository.existsByRunUuid(runId)).willReturn(true);

        RunCreateRequest request = new RunCreateRequest(runId, RunType.TEST_EASY20, null);

        assertThatThrownBy(() -> runService.create(1, request))
                .isInstanceOf(RunApiException.class)
                .extracting("code")
                .isEqualTo("RUN_ID_DUPLICATE");
    }

    @Test
    void createsDailyRunWithOwnedUnusedPrescription() {
        UUID runId = UUID.randomUUID();
        given(prescriptionReader.findOwnerUserId(301L)).willReturn(Optional.of(1));
        given(runSessionRepository.existsByPrescriptionId(301L)).willReturn(false);
        given(runSessionRepository.saveAndFlush(any(RunSession.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        RunCreateRequest request = new RunCreateRequest(runId, RunType.DAILY, 301L);

        RunSession created = runService.create(1, request);

        assertThat(created.getPrescriptionId()).isEqualTo(301L);
        assertThat(created.getRunType()).isEqualTo(RunType.DAILY);
    }

    @Test
    void rejectsPrescriptionOnTestRun() {
        RunCreateRequest request = new RunCreateRequest(
                UUID.randomUUID(),
                RunType.TEST_EASY20,
                301L
        );

        assertThatThrownBy(() -> runService.create(1, request))
                .isInstanceOf(RunApiException.class)
                .extracting("code")
                .isEqualTo("PRESCRIPTION_NOT_ALLOWED");
    }

    @Test
    void rejectsDailyRunWithoutPrescription() {
        RunCreateRequest request = new RunCreateRequest(UUID.randomUUID(), RunType.DAILY, null);

        assertThatThrownBy(() -> runService.create(1, request))
                .isInstanceOf(RunApiException.class)
                .extracting("code")
                .isEqualTo("PRESCRIPTION_REQUIRED");
    }

    @Test
    void rejectsTestWhenPrerequisiteIsNotCompleted() {
        given(runSessionRepository.existsByUserIdAndRunTypeAndStatus(
                1,
                RunType.TEST_EASY20,
                RunStatus.COMPLETED
        )).willReturn(false);

        RunCreateRequest request = new RunCreateRequest(
                UUID.randomUUID(),
                RunType.TEST_6MIN,
                null
        );

        assertThatThrownBy(() -> runService.create(1, request))
                .isInstanceOf(RunApiException.class)
                .extracting("code")
                .isEqualTo("TEST_SEQUENCE_INVALID");
    }

    @Test
    void mapsConcurrentRunIdConflictWithoutQueryingFailedTransaction() {
        UUID runId = UUID.randomUUID();
        RunCreateRequest request = new RunCreateRequest(runId, RunType.TEST_EASY20, null);
        given(runSessionRepository.saveAndFlush(any(RunSession.class)))
                .willThrow(new DataIntegrityViolationException(
                        "constraint " + RunSession.RUN_UUID_UNIQUE_CONSTRAINT
                ));

        assertThatThrownBy(() -> runService.create(1, request))
                .isInstanceOf(RunApiException.class)
                .extracting("code")
                .isEqualTo("RUN_ID_DUPLICATE");

        verify(runSessionRepository).existsByRunUuid(runId);
    }

    @Test
    void mapsConcurrentPrescriptionConflict() {
        UUID runId = UUID.randomUUID();
        given(prescriptionReader.findOwnerUserId(301L)).willReturn(Optional.of(1));
        given(runSessionRepository.existsByPrescriptionId(301L)).willReturn(false);
        given(runSessionRepository.saveAndFlush(any(RunSession.class)))
                .willThrow(new DataIntegrityViolationException(
                        "constraint " + RunSession.PRESCRIPTION_UNIQUE_CONSTRAINT
                ));

        RunCreateRequest request = new RunCreateRequest(runId, RunType.DAILY, 301L);

        assertThatThrownBy(() -> runService.create(1, request))
                .isInstanceOf(RunApiException.class)
                .extracting("code")
                .isEqualTo("PRESCRIPTION_ALREADY_USED");
    }
}

package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.MissingSequenceRange;
import com.isixs.paceon.api.running.dto.RunStreamEndRequest;
import com.isixs.paceon.api.running.dto.RunStreamEndResult;
import com.isixs.paceon.api.running.dto.RunTransferStatus;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.StreamEndRegistrationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RunStreamEndServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private RunTransferStatusService runTransferStatusService;

    @Mock
    private RunCompletionService runCompletionService;

    @Mock
    private RunSession runSession;

    private RunStreamEndService service;

    @BeforeEach
    void setUp() {
        service = new RunStreamEndService(
                runSessionRepository,
                runTransferStatusService,
                runCompletionService
        );
    }

    @Test
    void storesFirstDeclarationAndReturnsMissingRanges() {
        UUID runId = UUID.randomUUID();
        RunStreamEndRequest request = request(runId, 3, 3);
        RunTransferStatusData status = status(
                runId,
                3,
                3L,
                2,
                List.of(new MissingSequenceRange(2, 2)),
                RunTransferStatus.WAITING_FOR_SAMPLES
        );
        givenOwnedRun(runId);
        given(runSession.registerStreamEnd(
                org.mockito.ArgumentMatchers.eq(3),
                org.mockito.ArgumentMatchers.eq(3L),
                any(Instant.class)
        )).willReturn(StreamEndRegistrationResult.STORED);
        given(runTransferStatusService.getForDeclaredStream(runSession)).willReturn(status);

        RunStreamEndResult result = service.end(1, runId, request);

        assertThat(result.repeatedDeclaration()).isFalse();
        assertThat(result.data().transferStatus())
                .isEqualTo(RunTransferStatus.WAITING_FOR_SAMPLES);
        assertThat(result.data().processingStarted()).isFalse();
        verify(runCompletionService).completeIfReady(runSession, status);
    }

    @Test
    void returnsCurrentStateForSameDeclaration() {
        UUID runId = UUID.randomUUID();
        RunStreamEndRequest request = request(runId, 3, 3);
        RunTransferStatusData status = status(
                runId,
                3,
                3L,
                3,
                List.of(),
                RunTransferStatus.COMPLETE
        );
        givenOwnedRun(runId);
        given(runSession.registerStreamEnd(
                org.mockito.ArgumentMatchers.eq(3),
                org.mockito.ArgumentMatchers.eq(3L),
                any(Instant.class)
        )).willReturn(StreamEndRegistrationResult.UNCHANGED);
        given(runTransferStatusService.getForDeclaredStream(runSession)).willReturn(status);
        given(runCompletionService.completeIfReady(runSession, status)).willReturn(true);

        RunStreamEndResult result = service.end(1, runId, request);

        assertThat(result.repeatedDeclaration()).isTrue();
        assertThat(result.data().processingStarted()).isTrue();
    }

    @Test
    void rejectsChangedDeclaration() {
        UUID runId = UUID.randomUUID();
        RunStreamEndRequest request = request(runId, 3, 3);
        givenOwnedRun(runId);
        given(runSession.registerStreamEnd(
                org.mockito.ArgumentMatchers.eq(3),
                org.mockito.ArgumentMatchers.eq(3L),
                any(Instant.class)
        )).willReturn(StreamEndRegistrationResult.CONFLICT);

        assertThatThrownBy(() -> service.end(1, runId, request))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("STREAM_END_CONFLICT")
                );

        verify(runTransferStatusService, never()).getForDeclaredStream(any());
    }

    @Test
    void rejectsDeclarationWhenStoredBatchIsOutsideDeclaredRange() {
        UUID runId = UUID.randomUUID();
        RunStreamEndRequest request = request(runId, 3, 3);
        givenOwnedRun(runId);
        given(runSession.registerStreamEnd(
                org.mockito.ArgumentMatchers.eq(3),
                org.mockito.ArgumentMatchers.eq(3L),
                any(Instant.class)
        )).willReturn(StreamEndRegistrationResult.STORED);
        given(runTransferStatusService.getForDeclaredStream(runSession))
                .willThrow(RunApiException.invalidBatch(
                        "종료 선언의 샘플 순번 범위를 벗어난 배치가 존재합니다."
                ));

        assertThatThrownBy(() -> service.end(1, runId, request))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );

        verify(runCompletionService, never()).completeIfReady(any(), any());
    }

    @Test
    void rejectsImpossibleSampleRangeBeforeDatabaseAccess() {
        UUID runId = UUID.randomUUID();
        RunStreamEndRequest request = request(runId, 5, 3);

        assertThatThrownBy(() -> service.end(1, runId, request))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );

        verify(runSessionRepository, never()).findOwnedByRunUuidForUpdate(any(), any());
    }

    @Test
    void rejectsEmptyDeclaredStream() {
        UUID runId = UUID.randomUUID();
        RunStreamEndRequest request = request(runId, 0, 0);

        assertThatThrownBy(() -> service.end(1, runId, request))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );
    }

    private void givenOwnedRun(UUID runId) {
        given(runSessionRepository.findOwnedByRunUuidForUpdate(runId, 1))
                .willReturn(Optional.of(runSession));
    }

    private RunStreamEndRequest request(UUID runId, int count, long lastSequence) {
        return new RunStreamEndRequest(
                "RUN_METRICS_STREAM_ENDED",
                2,
                runId,
                count,
                lastSequence
        );
    }

    private RunTransferStatusData status(
            UUID runId,
            int expectedCount,
            long lastSequence,
            int receivedCount,
            List<MissingSequenceRange> missing,
            RunTransferStatus transferStatus
    ) {
        return new RunTransferStatusData(
                runId,
                true,
                expectedCount,
                lastSequence,
                receivedCount,
                missing,
                transferStatus
        );
    }
}

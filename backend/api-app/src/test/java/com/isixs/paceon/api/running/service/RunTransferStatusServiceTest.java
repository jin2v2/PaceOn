package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.MissingSequenceRange;
import com.isixs.paceon.api.running.dto.RunTransferStatus;
import com.isixs.paceon.api.running.dto.RunTransferStatusData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunChunkRepository;
import com.isixs.paceon.domain.running.repository.RunChunkSequenceRange;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RunTransferStatusServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private RunChunkRepository runChunkRepository;

    @Mock
    private RunSession runSession;

    private RunTransferStatusService service;

    @BeforeEach
    void setUp() {
        service = new RunTransferStatusService(runSessionRepository, runChunkRepository);
    }

    @Test
    void returnsReceivingAndOnlyCurrentlyObservableGapsBeforeStreamEnd() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of(
                range(3, 5),
                range(7, 8)
        ));

        RunTransferStatusData result = service.get(1, runId);

        assertThat(result.streamEndReceived()).isFalse();
        assertThat(result.expectedSampleCount()).isNull();
        assertThat(result.lastSequence()).isNull();
        assertThat(result.receivedUniqueSampleCount()).isEqualTo(5);
        assertThat(result.missingRanges()).containsExactly(new MissingSequenceRange(6, 6));
        assertThat(result.transferStatus()).isEqualTo(RunTransferStatus.RECEIVING);
    }

    @Test
    void returnsWaitingForSamplesAfterStreamEndWhenSequenceIsMissing() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        givenStreamEnd(8, 8);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of(
                range(1, 5),
                range(7, 8)
        ));

        RunTransferStatusData result = service.get(1, runId);

        assertThat(result.streamEndReceived()).isTrue();
        assertThat(result.expectedSampleCount()).isEqualTo(8);
        assertThat(result.lastSequence()).isEqualTo(8);
        assertThat(result.receivedUniqueSampleCount()).isEqualTo(7);
        assertThat(result.missingRanges()).containsExactly(new MissingSequenceRange(6, 6));
        assertThat(result.transferStatus()).isEqualTo(RunTransferStatus.WAITING_FOR_SAMPLES);
    }

    @Test
    void mergesOverlappingRangesAndReturnsComplete() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        givenStreamEnd(8, 8);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of(
                range(1, 5),
                range(2, 3),
                range(4, 8)
        ));

        RunTransferStatusData result = service.get(1, runId);

        assertThat(result.receivedUniqueSampleCount()).isEqualTo(8);
        assertThat(result.missingRanges()).isEmpty();
        assertThat(result.transferStatus()).isEqualTo(RunTransferStatus.COMPLETE);
    }

    @Test
    void derivesExpectedFirstSequenceFromCountAndLastSequence() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        givenStreamEnd(3, 5);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of(range(3, 5)));

        RunTransferStatusData result = service.get(1, runId);

        assertThat(result.missingRanges()).isEmpty();
        assertThat(result.transferStatus()).isEqualTo(RunTransferStatus.COMPLETE);
    }

    @Test
    void returnsWholeExpectedRangeWhenNoBatchArrivedAfterStreamEnd() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        givenStreamEnd(3, 3);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of());

        RunTransferStatusData result = service.get(1, runId);

        assertThat(result.receivedUniqueSampleCount()).isZero();
        assertThat(result.missingRanges()).containsExactly(new MissingSequenceRange(1, 3));
        assertThat(result.transferStatus()).isEqualTo(RunTransferStatus.WAITING_FOR_SAMPLES);
    }

    @Test
    void returnsCompleteForEmptyDeclaredStream() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        givenStreamEnd(0, 0);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of());

        RunTransferStatusData result = service.get(1, runId);

        assertThat(result.receivedUniqueSampleCount()).isZero();
        assertThat(result.missingRanges()).isEmpty();
        assertThat(result.transferStatus()).isEqualTo(RunTransferStatus.COMPLETE);
    }

    @Test
    void rejectsStreamEndWithoutCompletionMetadataAsInconsistentState() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(runSession.getStreamEndReceivedAt())
                .willReturn(Instant.parse("2026-09-17T01:00:00Z"));
        given(runSession.getExpectedSampleCount()).willReturn(null);
        given(runSession.getLastSequence()).willReturn(8L);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of());

        assertTransferStateInconsistent(() -> service.get(1, runId));
    }

    @Test
    void rejectsImpossibleDeclaredSampleRangeAsInconsistentState() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        givenStreamEnd(5, 3);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of());

        assertTransferStateInconsistent(() -> service.get(1, runId));
    }

    @Test
    void detectsStoredSequenceOutsideDeclaredRange() {
        UUID runId = UUID.randomUUID();
        given(runSession.getId()).willReturn(9001L);
        given(runSession.getRunUuid()).willReturn(runId);
        given(runSession.getExpectedSampleCount()).willReturn(3);
        given(runSession.getLastSequence()).willReturn(3L);
        given(runChunkRepository.findSequenceRanges(9001L)).willReturn(List.of(
                range(1, 3),
                range(4, 4)
        ));

        assertThatThrownBy(() -> service.getForDeclaredStream(runSession))
                .isInstanceOfSatisfying(RunApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST");
                });

        verify(runChunkRepository, times(1)).findSequenceRanges(9001L);
    }

    @Test
    void rejectsUnknownOrOtherUsersRun() {
        UUID runId = UUID.randomUUID();
        given(runSessionRepository.findByRunUuidAndUserId(runId, 1))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(1, runId))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RUN_NOT_FOUND")
                );
    }

    private void givenOwnedRun(UUID runId) {
        given(runSessionRepository.findByRunUuidAndUserId(runId, 1))
                .willReturn(Optional.of(runSession));
        given(runSession.getId()).willReturn(9001L);
        given(runSession.getRunUuid()).willReturn(runId);
    }

    private void givenStreamEnd(int expectedSampleCount, long lastSequence) {
        given(runSession.getStreamEndReceivedAt())
                .willReturn(Instant.parse("2026-09-17T01:00:00Z"));
        given(runSession.getExpectedSampleCount()).willReturn(expectedSampleCount);
        given(runSession.getLastSequence()).willReturn(lastSequence);
    }

    private void assertTransferStateInconsistent(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(RunApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(exception.getCode()).isEqualTo("TRANSFER_STATE_INCONSISTENT");
                });
    }

    private RunChunkSequenceRange range(long from, long to) {
        return new RunChunkSequenceRange() {
            @Override
            public Long getSeqFrom() {
                return from;
            }

            @Override
            public Long getSeqTo() {
                return to;
            }
        };
    }
}

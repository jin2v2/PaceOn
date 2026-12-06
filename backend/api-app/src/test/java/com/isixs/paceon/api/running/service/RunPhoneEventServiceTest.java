package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.PhoneEventRequest;
import com.isixs.paceon.api.running.dto.RunPhoneEventsData;
import com.isixs.paceon.api.running.dto.RunPhoneEventsRequest;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.api.running.idempotency.RunEventIdempotencyClaim;
import com.isixs.paceon.api.running.idempotency.RunEventIdempotencyStore;
import com.isixs.paceon.domain.running.entity.PhoneEvent;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.PhoneEventRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.PhoneEventType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RunPhoneEventServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private PhoneEventRepository phoneEventRepository;

    @Mock
    private RunEventIdempotencyStore idempotencyStore;

    @Mock
    private RunSession runSession;

    private RunPhoneEventService service;

    @BeforeEach
    void setUp() {
        service = new RunPhoneEventService(
                runSessionRepository,
                phoneEventRepository,
                idempotencyStore
        );
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void storesNewPhoneEvents() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        RunPhoneEventsRequest request = new RunPhoneEventsRequest(List.of(
                event(1000L, PhoneEventType.SEGMENT_START, (short) 0),
                event(2000L, PhoneEventType.APP_BACKGROUND, null)
        ));

        RunPhoneEventsData result = service.store(1, runId, null, request);

        ArgumentCaptor<List<PhoneEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(phoneEventRepository).saveAll(captor.capture());
        assertThat(captor.getValue())
                .extracting(PhoneEvent::getEventType)
                .containsExactly(PhoneEventType.SEGMENT_START, PhoneEventType.APP_BACKGROUND);
        assertThat(result.runId()).isEqualTo(runId);
        assertThat(result.acceptedCount()).isEqualTo(2);
    }

    @Test
    void acceptsRetryWithoutSavingSameEventAgain() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(phoneEventRepository.findAllByRunSessionId(9001L)).willReturn(List.of(
                PhoneEvent.create(
                        9001L,
                        1000L,
                        PhoneEventType.SEGMENT_END,
                        (short) 2
                )
        ));
        RunPhoneEventsRequest request = new RunPhoneEventsRequest(List.of(
                event(1000L, PhoneEventType.SEGMENT_END, (short) 2)
        ));

        RunPhoneEventsData result = service.store(1, runId, null, request);

        verify(phoneEventRepository, never()).saveAll(org.mockito.ArgumentMatchers.anyList());
        assertThat(result.acceptedCount()).isEqualTo(1);
    }

    @Test
    void acceptsRetryForExistingEventWithoutSegmentNumber() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        given(phoneEventRepository.findAllByRunSessionId(9001L)).willReturn(List.of(
                PhoneEvent.create(
                        9001L,
                        1000L,
                        PhoneEventType.APP_BACKGROUND,
                        null
                )
        ));
        RunPhoneEventsRequest request = new RunPhoneEventsRequest(List.of(
                event(1000L, PhoneEventType.APP_BACKGROUND, null)
        ));

        RunPhoneEventsData result = service.store(1, runId, null, request);

        verify(phoneEventRepository, never()).saveAll(org.mockito.ArgumentMatchers.anyList());
        verify(phoneEventRepository).findAllByRunSessionId(9001L);
        assertThat(result.acceptedCount()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void savesDuplicateEventInOneRequestOnlyOnce() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        PhoneEventRequest duplicated = event(1000L, PhoneEventType.APP_FOREGROUND, null);

        RunPhoneEventsData result = service.store(
                1,
                runId,
                null,
                new RunPhoneEventsRequest(List.of(duplicated, duplicated))
        );

        ArgumentCaptor<List<PhoneEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(phoneEventRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(result.acceptedCount()).isEqualTo(2);
    }

    @Test
    void rejectsUnknownOrOtherUsersRun() {
        UUID runId = UUID.randomUUID();
        given(runSessionRepository.findOwnedByRunUuidForUpdate(runId, 1))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.store(
                1,
                runId,
                null,
                new RunPhoneEventsRequest(List.of(event(
                        1000L,
                        PhoneEventType.USER_END_EARLY,
                        null
                )))
        )).isInstanceOfSatisfying(RunApiException.class, exception ->
                assertThat(exception.getCode()).isEqualTo("RUN_NOT_FOUND")
        );
    }

    @Test
    void returnsCachedResponseForCompletedIdempotencyKey() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        RunPhoneEventsRequest request = new RunPhoneEventsRequest(List.of(
                event(1000L, PhoneEventType.SEGMENT_START, (short) 0)
        ));
        given(idempotencyStore.claim(
                org.mockito.ArgumentMatchers.eq(1),
                org.mockito.ArgumentMatchers.eq(runId),
                org.mockito.ArgumentMatchers.eq("event-request-1"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(1)
        )).willReturn(RunEventIdempotencyClaim.replay(1));

        RunPhoneEventsData result = service.store(
                1,
                runId,
                "event-request-1",
                request
        );

        verify(phoneEventRepository, never()).saveAll(org.mockito.ArgumentMatchers.anyList());
        verify(idempotencyStore, never()).complete(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt()
        );
        assertThat(result.acceptedCount()).isEqualTo(1);
    }

    @Test
    void completesIdempotencyRecordOnlyAfterTransactionCommit() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        RunPhoneEventsRequest request = new RunPhoneEventsRequest(List.of(
                event(1000L, PhoneEventType.SEGMENT_START, (short) 0)
        ));
        given(idempotencyStore.claim(
                eq(1),
                eq(runId),
                eq("event-request-1"),
                anyString(),
                eq(1)
        )).willReturn(RunEventIdempotencyClaim.proceed(1));
        TransactionSynchronizationManager.initSynchronization();

        service.store(1, runId, "event-request-1", request);

        verify(idempotencyStore, never()).complete(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt()
        );
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
        verify(idempotencyStore).complete(
                eq(1),
                eq(runId),
                eq("event-request-1"),
                anyString(),
                eq(1)
        );
    }

    @Test
    void rejectsInvalidIdempotencyKeyBeforeClaimingIt() {
        UUID runId = UUID.randomUUID();
        givenOwnedRun(runId);
        RunPhoneEventsRequest request = new RunPhoneEventsRequest(List.of(
                event(1000L, PhoneEventType.SEGMENT_START, (short) 0)
        ));

        assertThatThrownBy(() -> service.store(1, runId, " ", request))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );

        verify(idempotencyStore, never()).claim(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt()
        );
    }

    private void givenOwnedRun(UUID runId) {
        given(runSessionRepository.findOwnedByRunUuidForUpdate(runId, 1))
                .willReturn(Optional.of(runSession));
        given(runSession.getId()).willReturn(9001L);
    }

    private PhoneEventRequest event(
            long occurredAtMs,
            PhoneEventType eventType,
            Short segmentNo
    ) {
        return new PhoneEventRequest(occurredAtMs, eventType, segmentNo);
    }
}

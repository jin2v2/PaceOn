package com.isixs.paceon.api.running.service;

import com.isixs.paceon.api.running.dto.PhoneEventRequest;
import com.isixs.paceon.api.running.dto.RunPhoneEventsData;
import com.isixs.paceon.api.running.dto.RunPhoneEventsRequest;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.api.running.idempotency.RunEventIdempotencyClaim;
import com.isixs.paceon.api.running.idempotency.RunEventIdempotencyStore;
import com.isixs.paceon.api.running.idempotency.RunPhoneEventsFingerprint;
import com.isixs.paceon.domain.running.entity.PhoneEvent;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.PhoneEventRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.PhoneEventType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class RunPhoneEventService {

    private final RunSessionRepository runSessionRepository;
    private final PhoneEventRepository phoneEventRepository;
    private final RunEventIdempotencyStore idempotencyStore;

    public RunPhoneEventService(
            RunSessionRepository runSessionRepository,
            PhoneEventRepository phoneEventRepository,
            RunEventIdempotencyStore idempotencyStore
    ) {
        this.runSessionRepository = runSessionRepository;
        this.phoneEventRepository = phoneEventRepository;
        this.idempotencyStore = idempotencyStore;
    }

    @Transactional
    public RunPhoneEventsData store(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            RunPhoneEventsRequest request
    ) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);
        Objects.requireNonNull(request);

        RunSession runSession = runSessionRepository
                .findOwnedByRunUuidForUpdate(runId, userId)
                .orElseThrow(RunApiException::runNotFound);
        Long runSessionId = Objects.requireNonNull(
                runSession.getId(),
                "영속화된 러닝 세션에 ID가 없습니다."
        );

        IdempotencyContext idempotency = claimIdempotency(
                userId,
                runId,
                idempotencyKey,
                request
        );
        if (idempotency != null && idempotency.claim().replay()) {
            return new RunPhoneEventsData(runId, idempotency.claim().acceptedCount());
        }

        boolean synchronizationActive = TransactionSynchronizationManager.isSynchronizationActive();
        if (idempotency != null && synchronizationActive) {
            registerIdempotencyCompletion(idempotency);
        }

        try {
            List<PhoneEvent> newEvents = collectNewEvents(runSessionId, request.events());
            if (!newEvents.isEmpty()) {
                phoneEventRepository.saveAll(newEvents);
            }
            if (idempotency != null && !synchronizationActive) {
                completeIdempotency(idempotency);
            }
        } catch (RuntimeException exception) {
            if (idempotency != null && !synchronizationActive) {
                releaseIdempotency(idempotency);
            }
            throw exception;
        }

        return new RunPhoneEventsData(runId, request.events().size());
    }

    private IdempotencyContext claimIdempotency(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            RunPhoneEventsRequest request
    ) {
        if (idempotencyKey == null) {
            return null;
        }
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw RunApiException.invalidBatch("Idempotency-Key는 1~64자여야 합니다.");
        }

        String fingerprint = RunPhoneEventsFingerprint.calculate(request);
        RunEventIdempotencyClaim claim = idempotencyStore.claim(
                userId,
                runId,
                idempotencyKey,
                fingerprint,
                request.events().size()
        );
        return new IdempotencyContext(
                userId,
                runId,
                idempotencyKey,
                fingerprint,
                claim
        );
    }

    private void registerIdempotencyCompletion(IdempotencyContext context) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                completeIdempotency(context);
            }

            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_COMMITTED) {
                    releaseIdempotency(context);
                }
            }
        });
    }

    private void completeIdempotency(IdempotencyContext context) {
        idempotencyStore.complete(
                context.userId(),
                context.runId(),
                context.idempotencyKey(),
                context.fingerprint(),
                context.claim().acceptedCount()
        );
    }

    private void releaseIdempotency(IdempotencyContext context) {
        idempotencyStore.release(
                context.userId(),
                context.runId(),
                context.idempotencyKey(),
                context.fingerprint()
        );
    }

    private List<PhoneEvent> collectNewEvents(
            Long runSessionId,
            List<PhoneEventRequest> requestedEvents
    ) {
        List<PhoneEvent> newEvents = new ArrayList<>();
        Set<EventKey> requestKeys = new HashSet<>();
        Set<EventKey> storedKeys = phoneEventRepository
                .findAllByRunSessionId(runSessionId)
                .stream()
                .map(EventKey::from)
                .collect(java.util.stream.Collectors.toSet());

        for (PhoneEventRequest requested : requestedEvents) {
            EventKey key = EventKey.from(requested);
            if (!requestKeys.add(key) || storedKeys.contains(key)) {
                continue;
            }

            newEvents.add(PhoneEvent.create(
                    runSessionId,
                    key.occurredAtMs(),
                    key.eventType(),
                    key.segmentNo()
            ));
        }
        return newEvents;
    }

    private record EventKey(
            Long occurredAtMs,
            PhoneEventType eventType,
            Short segmentNo
    ) {
        private static EventKey from(PhoneEventRequest event) {
            return new EventKey(event.occurredAtMs(), event.eventType(), event.segmentNo());
        }

        private static EventKey from(PhoneEvent event) {
            return new EventKey(event.getOccurredAtMs(), event.getEventType(), event.getSegmentNo());
        }
    }

    private record IdempotencyContext(
            Integer userId,
            UUID runId,
            String idempotencyKey,
            String fingerprint,
            RunEventIdempotencyClaim claim
    ) {
    }
}

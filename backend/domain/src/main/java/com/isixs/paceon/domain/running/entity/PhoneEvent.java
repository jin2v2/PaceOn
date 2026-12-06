package com.isixs.paceon.domain.running.entity;

import com.isixs.paceon.domain.running.type.PhoneEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.Objects;

@Entity
@Table(name = "phone_events")
public class PhoneEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_session_id", nullable = false, updatable = false)
    private Long runSessionId;

    @Column(name = "occurred_at_ms", nullable = false, updatable = false)
    private Long occurredAtMs;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 30, updatable = false)
    private PhoneEventType eventType;

    @Column(name = "segment_no", updatable = false)
    private Short segmentNo;

    protected PhoneEvent() {
    }

    private PhoneEvent(
            Long runSessionId,
            Long occurredAtMs,
            PhoneEventType eventType,
            Short segmentNo
    ) {
        if (occurredAtMs < 0) {
            throw new IllegalArgumentException("occurredAtMs must be non-negative");
        }
        if (segmentNo != null && segmentNo < 0) {
            throw new IllegalArgumentException("segmentNo must be non-negative");
        }

        this.runSessionId = Objects.requireNonNull(runSessionId);
        this.occurredAtMs = occurredAtMs;
        this.eventType = Objects.requireNonNull(eventType);
        this.segmentNo = segmentNo;
    }

    public static PhoneEvent create(
            Long runSessionId,
            Long occurredAtMs,
            PhoneEventType eventType,
            Short segmentNo
    ) {
        return new PhoneEvent(runSessionId, occurredAtMs, eventType, segmentNo);
    }

    public Long getId() {
        return id;
    }

    public Long getRunSessionId() {
        return runSessionId;
    }

    public Long getOccurredAtMs() {
        return occurredAtMs;
    }

    public PhoneEventType getEventType() {
        return eventType;
    }

    public Short getSegmentNo() {
        return segmentNo;
    }
}

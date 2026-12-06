package com.isixs.paceon.domain.running.entity;

import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import com.isixs.paceon.domain.running.type.RpeRegistrationResult;
import com.isixs.paceon.domain.running.type.StreamEndRegistrationResult;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(
        name = "run_sessions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = RunSession.RUN_UUID_UNIQUE_CONSTRAINT,
                        columnNames = "run_uuid"
                ),
                @UniqueConstraint(
                        name = RunSession.PRESCRIPTION_UNIQUE_CONSTRAINT,
                        columnNames = "prescription_id"
                )
        }
)
public class RunSession {

    public static final String RUN_UUID_UNIQUE_CONSTRAINT = "uq_run_sessions_run_uuid";
    public static final String PRESCRIPTION_UNIQUE_CONSTRAINT = "uq_run_sessions_prescription";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Integer userId;

    @Column(name = "prescription_id")
    private Long prescriptionId;

    @Column(name = "run_uuid", nullable = false, updatable = false)
    private UUID runUuid;

    @Enumerated(EnumType.STRING)
    @Column(name = "run_type", nullable = false, length = 20)
    private RunType runType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private RunStatus status;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "rpe_cr10")
    private Short rpeCr10;

    @Column(name = "raw_uri", columnDefinition = "text")
    private String rawUri;

    @Column(name = "expected_sample_count")
    private Integer expectedSampleCount;

    @Column(name = "last_sequence")
    private Long lastSequence;

    @Column(name = "stream_end_received_at")
    private Instant streamEndReceivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RunSession() {
    }

    private RunSession(
            Integer userId,
            Long prescriptionId,
            UUID runUuid,
            RunType runType,
            Instant createdAt
    ) {
        this.userId = Objects.requireNonNull(userId);
        this.prescriptionId = prescriptionId;
        this.runUuid = Objects.requireNonNull(runUuid);
        this.runType = Objects.requireNonNull(runType);
        this.status = RunStatus.CREATED;
        this.createdAt = Objects.requireNonNull(createdAt);
    }

    public static RunSession create(
            Integer userId,
            Long prescriptionId,
            UUID runUuid,
            RunType runType,
            Instant createdAt
    ) {
        return new RunSession(userId, prescriptionId, runUuid, runType, createdAt);
    }

    public Long getId() {
        return id;
    }

    public Integer getUserId() {
        return userId;
    }

    public Long getPrescriptionId() {
        return prescriptionId;
    }

    public UUID getRunUuid() {
        return runUuid;
    }

    public RunType getRunType() {
        return runType;
    }

    public RunStatus getStatus() {
        return status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public Short getRpeCr10() {
        return rpeCr10;
    }

    public RpeRegistrationResult registerRpe(short rpe) {
        if (rpe < 0 || rpe > 10) {
            throw new IllegalArgumentException("rpe must be between 0 and 10");
        }
        if (rpeCr10 == null) {
            rpeCr10 = rpe;
            return RpeRegistrationResult.STORED;
        }
        if (rpeCr10 == rpe) {
            return RpeRegistrationResult.UNCHANGED;
        }
        return RpeRegistrationResult.CONFLICT;
    }

    public void recordStartedAt(Instant sampleCapturedAt) {
        Objects.requireNonNull(sampleCapturedAt);
        if (startedAt == null || sampleCapturedAt.isBefore(startedAt)) {
            startedAt = sampleCapturedAt;
        }
        if (status == RunStatus.CREATED) {
            status = RunStatus.RUNNING;
        }
    }

    public StreamEndRegistrationResult registerStreamEnd(
            int expectedSampleCount,
            long lastSequence,
            Instant receivedAt
    ) {
        if (expectedSampleCount < 1) {
            throw new IllegalArgumentException("expectedSampleCount must be positive");
        }
        if (lastSequence < 0) {
            throw new IllegalArgumentException("lastSequence must be non-negative");
        }
        Objects.requireNonNull(receivedAt);

        if (streamEndReceivedAt == null) {
            this.expectedSampleCount = expectedSampleCount;
            this.lastSequence = lastSequence;
            this.streamEndReceivedAt = receivedAt;
            return StreamEndRegistrationResult.STORED;
        }
        if (Objects.equals(this.expectedSampleCount, expectedSampleCount)
                && Objects.equals(this.lastSequence, lastSequence)) {
            return StreamEndRegistrationResult.UNCHANGED;
        }
        return StreamEndRegistrationResult.CONFLICT;
    }

    public void markEnded(Instant lastSampleCapturedAt) {
        Objects.requireNonNull(lastSampleCapturedAt);
        if (endedAt == null) {
            endedAt = lastSampleCapturedAt;
        }
        if (status == RunStatus.CREATED
                || status == RunStatus.RUNNING
                || status == RunStatus.PAUSED) {
            status = RunStatus.ENDED;
        }
    }

    public String getRawUri() {
        return rawUri;
    }

    public Integer getExpectedSampleCount() {
        return expectedSampleCount;
    }

    public Long getLastSequence() {
        return lastSequence;
    }

    public Instant getStreamEndReceivedAt() {
        return streamEndReceivedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

package com.isixs.paceon.domain.running.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

@Entity
@IdClass(RunChunkId.class)
@Table(
        name = "run_chunks",
        indexes = @Index(
                name = "ix_run_chunks_session_sequence",
                columnList = "run_session_id, seq_from, seq_to"
        )
)
public class RunChunk {

    @Id
    @Column(name = "run_session_id", nullable = false, updatable = false)
    private Long runSessionId;

    @Id
    @Column(name = "batch_id", nullable = false, updatable = false)
    private UUID batchId;

    @Column(name = "seq_from", nullable = false, updatable = false)
    private Long seqFrom;

    @Column(name = "seq_to", nullable = false, updatable = false)
    private Long seqTo;

    @Column(name = "body", columnDefinition = "bytea")
    private byte[] body;

    @Column(name = "body_hash", nullable = false, updatable = false, length = 64)
    private String bodyHash;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "relayed_at")
    private Instant relayedAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    protected RunChunk() {
    }

    private RunChunk(
            Long runSessionId,
            UUID batchId,
            Long seqFrom,
            Long seqTo,
            byte[] body,
            String bodyHash,
            Instant receivedAt
    ) {
        this.runSessionId = Objects.requireNonNull(runSessionId);
        this.batchId = Objects.requireNonNull(batchId);
        this.seqFrom = Objects.requireNonNull(seqFrom);
        this.seqTo = Objects.requireNonNull(seqTo);
        this.body = Arrays.copyOf(Objects.requireNonNull(body), body.length);
        this.bodyHash = Objects.requireNonNull(bodyHash);
        this.receivedAt = Objects.requireNonNull(receivedAt);
    }

    public static RunChunk create(
            Long runSessionId,
            UUID batchId,
            Long seqFrom,
            Long seqTo,
            byte[] body,
            String bodyHash,
            Instant receivedAt
    ) {
        return new RunChunk(runSessionId, batchId, seqFrom, seqTo, body, bodyHash, receivedAt);
    }

    public Long getRunSessionId() {
        return runSessionId;
    }

    public UUID getBatchId() {
        return batchId;
    }

    public Long getSeqFrom() {
        return seqFrom;
    }

    public Long getSeqTo() {
        return seqTo;
    }

    public byte[] getBody() {
        return body == null ? null : Arrays.copyOf(body, body.length);
    }

    public String getBodyHash() {
        return bodyHash;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public Instant getRelayedAt() {
        return relayedAt;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }
}

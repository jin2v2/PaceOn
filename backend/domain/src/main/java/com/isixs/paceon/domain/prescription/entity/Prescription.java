package com.isixs.paceon.domain.prescription.entity;

import com.isixs.paceon.domain.prescription.type.Zone;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Entity
@Table(
        name = "prescriptions",
        indexes = @Index(
                name = Prescription.IDEMPOTENCY_UNIQUE_INDEX,
                columnList = "user_id,idempotency_key_hash",
                unique = true
        )
)
public class Prescription {

    public static final String IDEMPOTENCY_UNIQUE_INDEX = "uq_prescriptions_user_idempotency";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Integer userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "requested_zone", nullable = false, updatable = false, length = 2)
    private Zone requestedZone;

    @Enumerated(EnumType.STRING)
    @Column(name = "built_zone", nullable = false, updatable = false, length = 2)
    private Zone builtZone;

    @Column(name = "available_min", nullable = false, updatable = false)
    private Short availableMin;

    @Column(name = "target_distance_m", nullable = false, updatable = false)
    private Integer targetDistanceM;

    @Column(name = "capped", nullable = false, updatable = false)
    private boolean capped;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "flags", nullable = false, updatable = false)
    private List<String> flags;

    @Column(name = "idempotency_key_hash", length = 64, updatable = false)
    private String idempotencyKeyHash;

    @Column(name = "request_fingerprint", length = 64, updatable = false)
    private String requestFingerprint;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Prescription() {
    }

    private Prescription(
            Integer userId,
            Zone requestedZone,
            Zone builtZone,
            Short availableMin,
            Integer targetDistanceM,
            boolean capped,
            List<String> flags,
            String idempotencyKeyHash,
            String requestFingerprint,
            Instant createdAt
    ) {
        if (userId == null || userId < 1) {
            throw new IllegalArgumentException("userId must be positive");
        }
        if (availableMin == null || availableMin < 1 || availableMin > 240) {
            throw new IllegalArgumentException("availableMin must be between 1 and 240");
        }
        if (targetDistanceM == null || targetDistanceM < 0) {
            throw new IllegalArgumentException("targetDistanceM must be non-negative");
        }
        if ((idempotencyKeyHash == null) != (requestFingerprint == null)) {
            throw new IllegalArgumentException("idempotency hashes must both be present or absent");
        }
        validateSha256(idempotencyKeyHash, "idempotencyKeyHash");
        validateSha256(requestFingerprint, "requestFingerprint");

        this.userId = userId;
        this.requestedZone = Objects.requireNonNull(requestedZone);
        this.builtZone = Objects.requireNonNull(builtZone);
        this.availableMin = availableMin;
        this.targetDistanceM = targetDistanceM;
        this.capped = capped;
        this.flags = List.copyOf(Objects.requireNonNull(flags));
        this.idempotencyKeyHash = idempotencyKeyHash;
        this.requestFingerprint = requestFingerprint;
        this.createdAt = Objects.requireNonNull(createdAt);
    }

    public static Prescription create(
            Integer userId,
            Zone requestedZone,
            Zone builtZone,
            Short availableMin,
            Integer targetDistanceM,
            boolean capped,
            List<String> flags,
            String idempotencyKeyHash,
            String requestFingerprint,
            Instant createdAt
    ) {
        return new Prescription(
                userId,
                requestedZone,
                builtZone,
                availableMin,
                targetDistanceM,
                capped,
                flags,
                idempotencyKeyHash,
                requestFingerprint,
                createdAt
        );
    }

    public Long getId() { return id; }
    public Integer getUserId() { return userId; }
    public Zone getRequestedZone() { return requestedZone; }
    public Zone getBuiltZone() { return builtZone; }
    public Short getAvailableMin() { return availableMin; }
    public Integer getTargetDistanceM() { return targetDistanceM; }
    public boolean isCapped() { return capped; }
    public List<String> getFlags() { return flags == null ? List.of() : List.copyOf(flags); }
    public String getIdempotencyKeyHash() { return idempotencyKeyHash; }
    public String getRequestFingerprint() { return requestFingerprint; }
    public Instant getCreatedAt() { return createdAt; }

    private static void validateSha256(String value, String field) {
        if (value != null && !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " must be a lowercase SHA-256 value");
        }
    }
}

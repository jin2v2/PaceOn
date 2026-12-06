package com.isixs.paceon.domain.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "users", uniqueConstraints = @UniqueConstraint(name = "uq_users_google_sub", columnNames = "google_sub"))
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "google_sub", nullable = false, length = 255)
    private String googleSub;

    @Column(length = 8)
    private String nickname;

    @Column(name = "birth_year")
    private Short birthYear;

    @Column(name = "height_cm", precision = 4, scale = 1)
    private BigDecimal heightCm;

    @Column(name = "weight_kg", precision = 4, scale = 1)
    private BigDecimal weightKg;

    @Column(name = "profile_completed", nullable = false)
    private boolean profileCompleted;

    @Column(name = "consent_granted", nullable = false)
    private boolean consentGranted;

    @Column(name = "consent_updated_at")
    private Instant consentUpdatedAt;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }

    private User(String googleSub, Instant now) {
        this.googleSub = Objects.requireNonNull(googleSub);
        this.profileCompleted = false;
        this.consentGranted = false;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static User createGoogleUser(String googleSub, Instant now) {
        return new User(googleSub, Objects.requireNonNull(now));
    }

    @PrePersist
    void onPrePersist() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onPreUpdate() {
        updatedAt = Instant.now();
    }

    public Integer getId() { return id; }
    public String getGoogleSub() { return googleSub; }
    public String getNickname() { return nickname; }
    public Short getBirthYear() { return birthYear; }
    public BigDecimal getHeightCm() { return heightCm; }
    public BigDecimal getWeightKg() { return weightKg; }
    public boolean isProfileCompleted() { return profileCompleted; }
    public boolean isConsentGranted() { return consentGranted; }
    public Instant getConsentUpdatedAt() { return consentUpdatedAt; }
    public boolean isActive() { return active; }

    public void deactivate() { this.active = false; }

    public void changeNickname(String nickname) {
        Objects.requireNonNull(nickname);
        if (!Objects.equals(this.nickname, nickname)) {
            this.nickname = nickname;
        }
    }

    public void updateBodyProfile(Short birthYear, BigDecimal heightCm, BigDecimal weightKg) {
        if (!Objects.equals(this.birthYear, birthYear)) {
            this.birthYear = Objects.requireNonNull(birthYear);
        }
        if (!sameDecimal(this.heightCm, heightCm)) {
            this.heightCm = Objects.requireNonNull(heightCm);
        }
        if (!sameDecimal(this.weightKg, weightKg)) {
            this.weightKg = Objects.requireNonNull(weightKg);
        }
    }

    public boolean changeHeartRateConsent(boolean granted, Instant changedAt) {
        if (this.consentGranted == granted) {
            return false;
        }
        this.consentGranted = granted;
        this.consentUpdatedAt = Objects.requireNonNull(changedAt);
        return true;
    }

    private boolean sameDecimal(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    public void completeProfile(String nickname, Short birthYear, BigDecimal heightCm,
                                BigDecimal weightKg, boolean consentGranted, Instant consentUpdatedAt) {
        this.nickname = Objects.requireNonNull(nickname);
        this.birthYear = Objects.requireNonNull(birthYear);
        this.heightCm = Objects.requireNonNull(heightCm);
        this.weightKg = Objects.requireNonNull(weightKg);
        this.consentGranted = consentGranted;
        this.consentUpdatedAt = Objects.requireNonNull(consentUpdatedAt);
        this.profileCompleted = true;
    }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}

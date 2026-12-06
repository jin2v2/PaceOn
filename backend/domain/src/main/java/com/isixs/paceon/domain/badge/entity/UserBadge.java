package com.isixs.paceon.domain.badge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.Objects;

@Entity
@IdClass(UserBadgeId.class)
@Table(name = "user_badges")
public class UserBadge implements Persistable<UserBadgeId> {

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private Integer userId;

    @Id
    @Column(name = "badge_code", nullable = false, updatable = false, length = 60)
    private String badgeCode;

    @Column(name = "run_session_id")
    private Long runSessionId;

    @Column(name = "current_value", nullable = false)
    private Long currentValue;

    @Column(name = "earned_at")
    private Instant earnedAt;

    @Transient
    private boolean newEntity = true;

    protected UserBadge() {
    }

    private UserBadge(
            Integer userId,
            String badgeCode,
            Long runSessionId,
            Long currentValue,
            Instant earnedAt
    ) {
        this.userId = Objects.requireNonNull(userId);
        this.badgeCode = Objects.requireNonNull(badgeCode);
        this.runSessionId = runSessionId;
        this.currentValue = Objects.requireNonNull(currentValue);
        if (currentValue < 0) {
            throw new IllegalArgumentException("currentValue must not be negative");
        }
        this.earnedAt = earnedAt;
    }

    public static UserBadge create(
            Integer userId,
            String badgeCode,
            Long runSessionId,
            Long currentValue,
            Instant earnedAt
    ) {
        return new UserBadge(userId, badgeCode, runSessionId, currentValue, earnedAt);
    }

    public Integer getUserId() {
        return userId;
    }

    public String getBadgeCode() {
        return badgeCode;
    }

    public Long getRunSessionId() {
        return runSessionId;
    }

    public Long getCurrentValue() {
        return currentValue;
    }

    public Instant getEarnedAt() {
        return earnedAt;
    }

    @Override
    public UserBadgeId getId() {
        return new UserBadgeId(userId, badgeCode);
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        newEntity = false;
    }

    public boolean updateProgress(long currentValue) {
        if (currentValue < 0) {
            throw new IllegalArgumentException("currentValue must not be negative");
        }
        if (earnedAt != null || this.currentValue == currentValue) {
            return false;
        }
        this.currentValue = currentValue;
        return true;
    }

    public boolean earn(long currentValue, Long runSessionId, Instant earnedAt) {
        if (this.earnedAt != null) {
            return false;
        }
        if (currentValue < 0) {
            throw new IllegalArgumentException("currentValue must not be negative");
        }
        this.currentValue = currentValue;
        this.runSessionId = Objects.requireNonNull(runSessionId);
        this.earnedAt = Objects.requireNonNull(earnedAt);
        return true;
    }
}

package com.isixs.paceon.domain.ranking.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

@Entity
@Table(name = "rankings")
public class Ranking {

    @Id
    @Column(name = "user_id", nullable = false)
    private Integer userId;

    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;

    @Column(name = "tier", nullable = false)
    private Short tier;

    @Column(name = "distance_m", nullable = false)
    private Long distanceM;

    @Column(name = "best_1km_pace")
    private Integer best1KmPace;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Ranking() {
    }

    private Ranking(
            Integer userId,
            LocalDate weekStart,
            Short tier,
            Long distanceM,
            Integer best1KmPace,
            Instant updatedAt
    ) {
        this.userId = Objects.requireNonNull(userId);
        this.weekStart = Objects.requireNonNull(weekStart);
        this.tier = Objects.requireNonNull(tier);
        this.distanceM = Objects.requireNonNull(distanceM);
        this.best1KmPace = best1KmPace;
        this.updatedAt = Objects.requireNonNull(updatedAt);
    }

    public static Ranking create(
            Integer userId,
            LocalDate weekStart,
            short tier,
            long distanceM,
            Integer best1KmPace,
            Instant updatedAt
    ) {
        return new Ranking(userId, weekStart, tier, distanceM, best1KmPace, updatedAt);
    }

    public Integer getUserId() {
        return userId;
    }

    public LocalDate getWeekStart() {
        return weekStart;
    }

    public Short getTier() {
        return tier;
    }

    public Long getDistanceM() {
        return distanceM;
    }

    public Integer getBest1KmPace() {
        return best1KmPace;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}

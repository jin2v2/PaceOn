package com.isixs.paceon.worker.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

/** Recomputes the target-week ranking snapshot from committed run facts. */
public final class RankingSnapshotService {

    static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

    private final Clock clock;

    public RankingSnapshotService() {
        this(Clock.systemUTC());
    }

    RankingSnapshotService(Clock clock) {
        this.clock = clock.withZone(SERVICE_ZONE);
    }

    /**
     * Recomputes the existing ranking snapshot week. If no snapshot exists,
     * the latest eligible daily run determines the initial snapshot week.
     * Newer-week eligible runs leave an existing snapshot unchanged until week-close.
     *
     * @return true when a snapshot was created or updated
     */
    public boolean recompute(Connection connection, int userId) throws SQLException {
        LocalDate storedWeekStart;
        try (var statement = connection.prepareStatement(
                "SELECT week_start FROM public.rankings WHERE user_id=? FOR UPDATE")) {
            statement.setInt(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    storedWeekStart = null;
                } else {
                    storedWeekStart = result.getDate(1).toLocalDate();
                }
            }
        }

        Instant latestEligibleEndedAt = latestEligibleDailyEndedAt(connection, userId);
        LocalDate latestEligibleWeekStart = latestEligibleEndedAt == null ? null : weekStartFor(latestEligibleEndedAt);
        if (storedWeekStart != null && latestEligibleWeekStart != null
                && latestEligibleWeekStart.isAfter(storedWeekStart)) {
            return false;
        }

        LocalDate targetWeekStart = storedWeekStart == null ? latestEligibleWeekStart : storedWeekStart;
        if (targetWeekStart == null) {
            return false;
        }
        LocalDate weekEnd = targetWeekStart.plusWeeks(1);

        Aggregate aggregate = aggregate(connection, userId, targetWeekStart, weekEnd);

        if (storedWeekStart == null) {
            if (aggregate.matchingRunCount() == 0) {
                return false;
            }
            long distanceM = roundedWholeMeters(aggregate.distance() == null ? BigDecimal.ZERO : aggregate.distance());
            try (var statement = connection.prepareStatement("""
                    INSERT INTO public.rankings(user_id,week_start,tier,distance_m,best_1km_pace,updated_at)
                    VALUES (?,?,?,?,?,?)
                    """)) {
                statement.setInt(1, userId);
                statement.setDate(2, Date.valueOf(targetWeekStart));
                statement.setInt(3, 1);
                statement.setLong(4, distanceM);
                if (aggregate.bestPace() == null) {
                    statement.setNull(5, Types.INTEGER);
                } else {
                    statement.setInt(5, aggregate.bestPace());
                }
                statement.setTimestamp(6, Timestamp.from(clock.instant()));
                statement.executeUpdate();
            }
            return true;
        }

        updateAggregate(connection, userId, targetWeekStart, aggregate);
        return true;
    }

    /** Recomputes a specific existing week after week-close advances its snapshot. */
    boolean recomputeWeek(Connection connection, int userId, LocalDate targetWeekStart) throws SQLException {
        Aggregate aggregate = aggregate(connection, userId, targetWeekStart, targetWeekStart.plusWeeks(1));
        updateAggregate(connection, userId, targetWeekStart, aggregate);
        return true;
    }

    private void updateAggregate(Connection connection, int userId, LocalDate targetWeekStart, Aggregate aggregate)
            throws SQLException {
        long distanceM = roundedWholeMeters(aggregate.distance() == null ? BigDecimal.ZERO : aggregate.distance());
        try (var statement = connection.prepareStatement("""
                UPDATE public.rankings
                   SET distance_m=?, best_1km_pace=?, updated_at=?
                 WHERE user_id=? AND week_start=?
                """)) {
            statement.setLong(1, distanceM);
            if (aggregate.bestPace() == null) {
                statement.setNull(2, Types.INTEGER);
            } else {
                statement.setInt(2, aggregate.bestPace());
            }
            statement.setTimestamp(3, Timestamp.from(clock.instant()));
            statement.setInt(4, userId);
            statement.setDate(5, Date.valueOf(targetWeekStart));
            statement.executeUpdate();
        }
    }

    private static Aggregate aggregate(Connection connection, int userId, LocalDate weekStart, LocalDate weekEnd)
            throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT COUNT(*), SUM(result.distance_m), MIN(result.best_1km_pace)
                FROM public.run_sessions session
                JOIN public.run_results result ON result.run_session_id = session.id
                WHERE session.user_id=?
                  AND session.run_type='DAILY'
                  AND session.status='COMPLETED'
                  AND session.ended_at>=?
                  AND session.ended_at<?
                """)) {
            statement.setInt(1, userId);
            statement.setTimestamp(2, Timestamp.from(weekStart.atStartOfDay(SERVICE_ZONE).toInstant()));
            statement.setTimestamp(3, Timestamp.from(weekEnd.atStartOfDay(SERVICE_ZONE).toInstant()));
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                long matchingRunCount = result.getLong(1);
                BigDecimal distance = result.getBigDecimal(2);
                int pace = result.getInt(3);
                Integer bestPace = result.wasNull() ? null : pace;
                return new Aggregate(matchingRunCount, distance, bestPace);
            }
        }
    }

    private static Instant latestEligibleDailyEndedAt(Connection connection, int userId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT MAX(session.ended_at)
                FROM public.run_sessions session
                JOIN public.run_results result ON result.run_session_id = session.id
                WHERE session.user_id=?
                  AND session.run_type='DAILY'
                  AND session.status='COMPLETED'
                  AND session.ended_at IS NOT NULL
                """)) {
            statement.setInt(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                Timestamp endedAt = result.getTimestamp(1);
                return endedAt == null ? null : endedAt.toInstant();
            }
        }
    }

    static LocalDate weekStartFor(Instant endedAt) {
        return endedAt.atZone(SERVICE_ZONE)
                .toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    static long roundedWholeMeters(BigDecimal distance) {
        try {
            return distance.setScale(0, RoundingMode.HALF_UP).longValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalStateException("Ranking distance is outside the supported range", exception);
        }
    }

    private record Aggregate(long matchingRunCount, BigDecimal distance, Integer bestPace) {}
}

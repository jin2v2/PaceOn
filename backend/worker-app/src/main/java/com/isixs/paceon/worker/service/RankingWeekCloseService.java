package com.isixs.paceon.worker.service;

import java.sql.Connection;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Seals the previous ranking snapshot and advances it into the current week. */
public final class RankingWeekCloseService {
    private static final Logger LOG = LoggerFactory.getLogger(RankingWeekCloseService.class);
    private static final ZoneId SERVICE_ZONE = RankingSnapshotService.SERVICE_ZONE;

    private final ServicePipeline.Connections connections;
    private final RankingSnapshotService rankingSnapshotService;
    private final Clock clock;

    public RankingWeekCloseService(
            ServicePipeline.Connections connections,
            RankingSnapshotService rankingSnapshotService
    ) {
        this(connections, rankingSnapshotService, Clock.systemUTC());
    }

    RankingWeekCloseService(
            ServicePipeline.Connections connections,
            RankingSnapshotService rankingSnapshotService,
            Clock clock
    ) {
        this.connections = connections;
        this.rankingSnapshotService = rankingSnapshotService;
        this.clock = clock.withZone(SERVICE_ZONE);
    }

    /** Repeatedly closes the oldest stale snapshot week until the current week is reached. */
    @Scheduled(fixedDelayString = "${PACEON_WORKER_RANKING_CLOSE_MS:60000}", initialDelayString = "${PACEON_WORKER_RANKING_CLOSE_INITIAL_DELAY_MS:5000}")
    public void scheduledClose() {
        try {
            closePreviousWeek();
        } catch (SQLException exception) {
            LOG.warn("ranking week-close retry type={}", exception.getClass().getSimpleName());
        }
    }

    int closePreviousWeek() throws SQLException {
        LocalDate currentWeek = weekStart(clock.instant());
        Instant now = clock.instant();
        Set<Integer> processedUsers = new HashSet<>();
        try (Connection connection = connections.open()) {
            while (true) {
                LocalDate staleWeek = oldestStaleWeek(connection, currentWeek);
                if (staleWeek == null) break;
                if (closeWeek(connection, staleWeek, currentWeek, now, processedUsers) == 0) break;
            }
        }
        return processedUsers.size();
    }

    static LocalDate weekStart(Instant instant) {
        return instant.atZone(SERVICE_ZONE).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    static int nextTier(short currentTier, long previousWeekDistanceM) {
        long raw = Math.min(5L, Math.max(1L, previousWeekDistanceM / 10_000L + 1L));
        return (int) Math.max(raw, Math.max(1, currentTier - 1));
    }

    private int closeWeek(
            Connection connection,
            LocalDate staleWeek,
            LocalDate currentWeek,
            Instant now,
            Set<Integer> processedUsers
    ) throws SQLException {
        connection.setAutoCommit(false);
        List<Integer> userIds = weekUsers(connection, staleWeek);
        if (userIds.isEmpty()) {
            connection.commit();
            connection.setAutoCommit(true);
            return 0;
        }

        List<Integer> locked = new ArrayList<>();
        try {
            // Ranking badges require one immutable view of the whole closing week.
            // Keep this batch atomic, but release it before moving to the next week.
            for (Integer userId : userIds) {
                if (!ServicePipeline.lock(connection, userId)) {
                    connection.rollback();
                    return 0;
                }
                locked.add(userId);
            }

            List<SnapshotRow> rows = snapshotRows(connection, staleWeek);
            Map<Integer, RankValues> ranks = ranks(rows);
            LocalDate nextWeek = staleWeek.plusWeeks(1);
            if (nextWeek.isAfter(currentWeek)) {
                throw new IllegalStateException("Ranking close target must precede or equal current week");
            }
            for (SnapshotRow row : rows) {
                RankValues value = ranks.get(row.userId());
                awardRankBadges(connection, row, value, now);
                int nextTier = nextTier(row.tier(), row.distanceM());
                awardTierBadges(connection, row.userId(), row.tier(), nextTier, now);
                advanceSnapshot(connection, row.userId(), nextWeek, nextTier, now);
                // Force recomputation of this intermediate week. The normal path
                // protects an existing snapshot from newer-week data, which is
                // correct for replay but would skip a stale catch-up step here.
                rankingSnapshotService.recomputeWeek(connection, row.userId(), nextWeek);
                processedUsers.add(row.userId());
            }
            connection.commit();
            return rows.size();
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            for (Integer userId : locked) {
                try {
                    ServicePipeline.unlock(connection, userId);
                } catch (SQLException unlockException) {
                    LOG.warn("ranking week-close unlock retry type={}", unlockException.getClass().getSimpleName());
                }
            }
            connection.setAutoCommit(true);
        }
    }

    private static LocalDate oldestStaleWeek(Connection connection, LocalDate currentWeek) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT MIN(week_start) FROM public.rankings WHERE week_start < ?")) {
            statement.setDate(1, Date.valueOf(currentWeek));
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                Date week = result.getDate(1);
                return week == null ? null : week.toLocalDate();
            }
        }
    }

    private static List<Integer> weekUsers(Connection connection, LocalDate weekStart) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT user_id FROM public.rankings WHERE week_start=? ORDER BY user_id")) {
            statement.setDate(1, Date.valueOf(weekStart));
            try (ResultSet result = statement.executeQuery()) {
                List<Integer> ids = new ArrayList<>();
                while (result.next()) ids.add(result.getInt(1));
                return ids;
            }
        }
    }

    private static List<SnapshotRow> snapshotRows(Connection connection, LocalDate weekStart) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT user_id, tier, distance_m, best_1km_pace
                  FROM public.rankings
                 WHERE week_start=?
                 ORDER BY user_id
                FOR UPDATE
                """)) {
            statement.setDate(1, Date.valueOf(weekStart));
            try (ResultSet result = statement.executeQuery()) {
                List<SnapshotRow> rows = new ArrayList<>();
                while (result.next()) {
                    int pace = result.getInt(4);
                    rows.add(new SnapshotRow(result.getInt(1), result.getShort(2), result.getLong(3),
                            result.wasNull() ? null : pace));
                }
                return rows;
            }
        }
    }

    private static Map<Integer, RankValues> ranks(List<SnapshotRow> rows) {
        Map<Short, List<SnapshotRow>> byTier = new LinkedHashMap<>();
        for (SnapshotRow row : rows) byTier.computeIfAbsent(row.tier(), ignored -> new ArrayList<>()).add(row);
        Map<Integer, RankValues> result = new HashMap<>();
        for (List<SnapshotRow> tierRows : byTier.values()) {
            Map<Integer, Integer> distanceRanks = competitionRanks(tierRows, Comparator.comparingLong(SnapshotRow::distanceM).reversed(), true);
            List<SnapshotRow> paceRows = tierRows.stream().filter(row -> row.bestPace() != null).toList();
            Map<Integer, Integer> paceRanks = competitionRanks(paceRows, Comparator.comparingInt(SnapshotRow::bestPace), false);
            for (SnapshotRow row : tierRows) {
                result.put(row.userId(), new RankValues(distanceRanks.get(row.userId()), paceRanks.get(row.userId())));
            }
        }
        return result;
    }

    private static Map<Integer, Integer> competitionRanks(
            List<SnapshotRow> rows,
            Comparator<SnapshotRow> comparator,
            boolean distance
    ) {
        List<SnapshotRow> sorted = rows.stream().sorted(comparator).toList();
        Map<Integer, Integer> ranks = new HashMap<>();
        SnapshotRow previous = null;
        int rank = 0;
        for (int index = 0; index < sorted.size(); index++) {
            SnapshotRow current = sorted.get(index);
            if (previous == null || (distance ? previous.distanceM() != current.distanceM()
                    : !previous.bestPace().equals(current.bestPace()))) rank = index + 1;
            ranks.put(current.userId(), rank);
            previous = current;
        }
        return ranks;
    }

    private static void awardRankBadges(Connection connection, SnapshotRow row, RankValues ranks, Instant earnedAt)
            throws SQLException {
        if (row.distanceM() > 0 && ranks.distanceRank() != null) {
            if (ranks.distanceRank() == 1) {
                awardBadge(connection, row.userId(), "WEEKLY_RANK_1ST_DISTANCE", earnedAt);
                awardBadge(connection, row.userId(), "WEEKLY_RANK_TOP10_DISTANCE", earnedAt);
            } else if (ranks.distanceRank() <= 10) {
                awardBadge(connection, row.userId(), "WEEKLY_RANK_TOP10_DISTANCE", earnedAt);
            }
        }
        if (ranks.paceRank() != null) {
            if (ranks.paceRank() == 1) {
                awardBadge(connection, row.userId(), "WEEKLY_RANK_1ST_PACE", earnedAt);
                awardBadge(connection, row.userId(), "WEEKLY_RANK_TOP10_PACE", earnedAt);
            } else if (ranks.paceRank() <= 10) {
                awardBadge(connection, row.userId(), "WEEKLY_RANK_TOP10_PACE", earnedAt);
            }
        }
    }

    private static void awardTierBadges(Connection connection, int userId, short currentTier, int nextTier, Instant earnedAt)
            throws SQLException {
        for (int tier = currentTier + 1; tier <= nextTier; tier++) {
            awardBadge(connection, userId, "TIER_REACHED_" + tier, earnedAt);
        }
    }

    private static void awardBadge(Connection connection, int userId, String badgeCode, Instant earnedAt)
            throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO public.user_badges(user_id,badge_code,run_session_id,current_value,earned_at)
                SELECT ?, ?, NULL, 1, ?
                 WHERE EXISTS (SELECT 1 FROM public.badges WHERE badge_code=?)
                ON CONFLICT (user_id,badge_code) DO UPDATE SET
                    current_value=EXCLUDED.current_value,
                    earned_at=COALESCE(user_badges.earned_at, EXCLUDED.earned_at)
                """)) {
            statement.setInt(1, userId);
            statement.setString(2, badgeCode);
            statement.setTimestamp(3, Timestamp.from(earnedAt));
            statement.setString(4, badgeCode);
            statement.executeUpdate();
        }
    }

    private static void advanceSnapshot(Connection connection, int userId, LocalDate newWeekStart, int nextTier, Instant now)
            throws SQLException {
        try (var statement = connection.prepareStatement("""
                UPDATE public.rankings
                   SET week_start=?, tier=?, distance_m=0, best_1km_pace=NULL, updated_at=?
                 WHERE user_id=?
                """)) {
            statement.setDate(1, Date.valueOf(newWeekStart));
            statement.setInt(2, nextTier);
            statement.setTimestamp(3, Timestamp.from(now));
            statement.setInt(4, userId);
            statement.executeUpdate();
        }
    }

    private record SnapshotRow(int userId, short tier, long distanceM, Integer bestPace) {}
    private record RankValues(Integer distanceRank, Integer paceRank) {}
}

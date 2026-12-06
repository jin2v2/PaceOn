package com.isixs.paceon.domain.ranking.repository;

import com.isixs.paceon.domain.ranking.entity.Ranking;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.Instant;
import java.util.List;

public interface RankingRepository extends JpaRepository<Ranking, Integer> {
    // Rank uses the score alone; display position makes tied rows and neighbors deterministic.
    @Query(value = """
            WITH reached AS (
                SELECT session.user_id,
                       MAX(session.ended_at) AS distance_reached_at
                FROM run_sessions session
                JOIN run_results result ON result.run_session_id = session.id
                WHERE session.run_type = 'DAILY'
                  AND session.status = 'COMPLETED'
                  AND session.ended_at >= :weekStartAt
                  AND session.ended_at < :weekEndAt
                GROUP BY session.user_id
            ), pace_reached AS (
                SELECT session.user_id,
                       MIN(session.ended_at) AS pace_reached_at
                FROM run_sessions session
                JOIN run_results result ON result.run_session_id = session.id
                JOIN rankings ranking ON ranking.user_id = session.user_id
                WHERE session.run_type = 'DAILY'
                  AND session.status = 'COMPLETED'
                  AND session.ended_at >= :weekStartAt
                  AND session.ended_at < :weekEndAt
                  AND ranking.week_start = :weekStart
                  AND result.best_1km_pace = ranking.best_1km_pace
                GROUP BY session.user_id
            ), ranked AS (
                SELECT r.user_id, u.nickname, r.tier, r.distance_m, r.best_1km_pace,
                       reached.distance_reached_at, pace_reached.pace_reached_at,
                       RANK() OVER (ORDER BY
                           CASE WHEN :metric = 'DISTANCE' THEN r.distance_m END DESC,
                           CASE WHEN :metric = 'PACE' THEN r.best_1km_pace END ASC) AS score_rank,
                       ROW_NUMBER() OVER (ORDER BY
                           CASE WHEN :metric = 'DISTANCE' THEN r.distance_m END DESC,
                           CASE WHEN :metric = 'PACE' THEN r.best_1km_pace END ASC,
                           CASE WHEN :metric = 'DISTANCE' THEN reached.distance_reached_at END ASC NULLS LAST,
                           CASE WHEN :metric = 'PACE' THEN pace_reached.pace_reached_at END ASC NULLS LAST,
                           r.user_id ASC) AS display_position
                FROM rankings r
                JOIN users u ON u.id = r.user_id
                LEFT JOIN reached ON reached.user_id = r.user_id
                LEFT JOIN pace_reached ON pace_reached.user_id = r.user_id
                WHERE r.week_start = :weekStart AND r.tier = :tier
                  AND (:metric = 'DISTANCE' OR r.best_1km_pace IS NOT NULL)
            ), positioned AS (
                SELECT ranked.*,
                       MAX(CASE WHEN user_id = :userId THEN display_position END) OVER () AS my_position
                FROM ranked
            )
            SELECT score_rank AS "rank", display_position AS "displayPosition", user_id AS "userId",
                   nickname AS "nickname", tier AS "tier", distance_m AS "distanceM",
                   best_1km_pace AS "best1KmPace"
            FROM positioned
            WHERE score_rank <= 100
               OR display_position BETWEEN my_position - 2 AND my_position + 2
            ORDER BY display_position
            """, nativeQuery = true)
            List<RankingRow> findWeeklyEntries(
            @Param("weekStart") LocalDate weekStart,
            @Param("weekStartAt") Instant weekStartAt,
            @Param("weekEndAt") Instant weekEndAt,
            @Param("tier") int tier,
            @Param("metric") String metric,
            @Param("userId") Integer userId);
}

package com.isixs.paceon.worker.service;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** PostgreSQL coverage for sequential ranking week-close and badge persistence. */
@EnabledIfEnvironmentVariable(named = "PACEON_SERVICE_TEST_JDBC_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/paceon_worker_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RankingWeekCloseServicePostgresTest {

    private static final Instant DEFAULT_NOW = Instant.parse("2026-09-20T15:05:00Z");
    private static final Instant THREE_WEEKS_LATER = Instant.parse("2026-10-12T00:05:00Z");

    private ServicePipeline.Connections connections;
    private RankingSnapshotService snapshotService;
    private RankingWeekCloseService weekClose;

    @BeforeAll
    void setupSchema() throws Exception {
        assertThat(System.getenv("PACEON_SERVICE_TEST_ALLOW_RESET")).isEqualTo("true");
        connections = () -> DriverManager.getConnection(
                System.getenv("PACEON_SERVICE_TEST_JDBC_URL"),
                System.getenv("PACEON_SERVICE_TEST_DB_USER"),
                System.getenv("PACEON_SERVICE_TEST_DB_PASSWORD"));
        try (Connection connection = connections.open()) {
            executeResource(connection, "/service/service-schema.sql");
        }
        snapshotService = new RankingSnapshotService(Clock.fixed(DEFAULT_NOW, ZoneOffset.UTC));
        weekClose = new RankingWeekCloseService(connections, snapshotService, Clock.fixed(DEFAULT_NOW, ZoneOffset.UTC));
        ensureRankingBadges();
    }

    @AfterAll
    void cleanup() throws Exception {
        if (connections == null) return;
        try (Connection connection = connections.open()) {
            ServicePipeline.execute(connection, "TRUNCATE public.rankings,public.users RESTART IDENTITY CASCADE");
        }
    }

    @BeforeEach
    void reset() throws Exception {
        try (Connection connection = connections.open()) {
            ServicePipeline.execute(connection, "TRUNCATE public.rankings,public.users RESTART IDENTITY CASCADE");
            ServicePipeline.execute(connection,
                    "INSERT INTO public.users(id,profile_completed,consent_granted,is_active,created_at) VALUES (7,true,true,true,now())");
            ServicePipeline.execute(connection, """
                    INSERT INTO public.rankings(user_id,week_start,tier,distance_m,best_1km_pace,updated_at)
                    VALUES (7,'2026-09-14',1,0,NULL,?)
                    """, Timestamp.from(DEFAULT_NOW));
        }
    }

    @Test
    void catchesUpThreeEmptyWeeksOneTierAtATime() throws Exception {
        sql("UPDATE public.rankings SET week_start='2026-09-21',tier=4 WHERE user_id=7");
        RankingWeekCloseService delayedClose = delayedClose();

        assertThat(delayedClose.closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-10-12");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("1");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("0");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isNull();
    }

    @Test
    void recomputesIntermediateWeekBeforeCalculatingFollowingTier() throws Exception {
        sql("UPDATE public.rankings SET week_start='2026-09-21',tier=1 WHERE user_id=7");
        seedRun(101, 7, "2026-09-29T01:00:00Z", new BigDecimal("35000.0"), 250);

        assertThat(delayedClose().closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-10-12");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("3");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("0");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isNull();
    }

    @Test
    void awardsEveryTierReachedBadgeAndRemainsIdempotent() throws Exception {
        sql("UPDATE public.rankings SET tier=1,distance_m=35000 WHERE user_id=7");

        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("4");
        assertBadge("TIER_REACHED_2");
        assertBadge("TIER_REACHED_3");
        assertBadge("TIER_REACHED_4");

        // Rewind only the dedicated fixture row to exercise the real PostgreSQL upsert.
        sql("UPDATE public.rankings SET week_start='2026-09-14',tier=1,distance_m=35000 WHERE user_id=7");
        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);
        assertBadge("TIER_REACHED_2");
        assertBadge("TIER_REACHED_3");
        assertBadge("TIER_REACHED_4");
    }

    @Test
    void doesNotAwardTierReachedBadgeOnDemotionOrMaintenance() throws Exception {
        sql("UPDATE public.rankings SET tier=4,distance_m=0 WHERE user_id=7");
        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("3");
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code LIKE 'TIER_REACHED_%'"))
                .isEqualTo("0");

        resetFixture();
        sql("UPDATE public.rankings SET tier=3,distance_m=25000 WHERE user_id=7");
        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("3");
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code LIKE 'TIER_REACHED_%'"))
                .isEqualTo("0");
    }

    @Test
    void awardsCompetitionRankBadgesForDistanceAndPaceAndSkipsEmptyCandidates() throws Exception {
        seedRanking(8, 2, 10000, 100);
        seedRanking(9, 2, 9000, 110);
        seedRanking(10, 2, 8000, 120);
        seedRanking(11, 2, 7000, 130);
        seedRanking(12, 2, 6000, 140);
        seedRanking(13, 2, 5000, 150);
        seedRanking(14, 2, 4000, 160);
        seedRanking(15, 2, 3000, 170);
        seedRanking(16, 2, 2000, 180);
        seedRanking(17, 2, 2000, 180);
        seedRanking(18, 2, 0, null);
        sql("UPDATE public.rankings SET tier=2,distance_m=10000,best_1km_pace=100 WHERE user_id=7");

        assertThat(weekClose.closePreviousWeek()).isEqualTo(12);
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE badge_code='WEEKLY_RANK_1ST_DISTANCE' AND earned_at IS NOT NULL"))
                .isEqualTo("2");
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE badge_code='WEEKLY_RANK_TOP10_DISTANCE' AND earned_at IS NOT NULL"))
                .isEqualTo("11");
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE badge_code='WEEKLY_RANK_1ST_PACE' AND earned_at IS NOT NULL"))
                .isEqualTo("2");
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE badge_code='WEEKLY_RANK_TOP10_PACE' AND earned_at IS NOT NULL"))
                .isEqualTo("11");
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=18")).isEqualTo("0");
    }

    @Test
    void rollsBackSnapshotAndBadgesWhenNextWeekRecomputeFails() throws Exception {
        sql("UPDATE public.rankings SET tier=1,distance_m=35000 WHERE user_id=7");
        try (Connection connection = connections.open()) {
            ServicePipeline.execute(connection, "DROP TABLE public.run_results");
        }

        try {
            assertThatThrownBy(() -> weekClose.closePreviousWeek()).isInstanceOf(Exception.class);
            assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-14");
            assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("1");
            assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("35000");
            assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7")).isEqualTo("0");
        } finally {
            try (Connection connection = connections.open()) {
                executeResource(connection, "/service/service-schema.sql");
            }
        }
    }

    @Test
    void doesNotChangeSnapshotWhenUserAdvisoryLockIsHeld() throws Exception {
        sql("UPDATE public.rankings SET tier=1,distance_m=35000 WHERE user_id=7");
        try (Connection held = connections.open()) {
            boolean acquired = ServicePipeline.lock(held, 7);
            assertThat(acquired).isTrue();
            try {
                assertThat(weekClose.closePreviousWeek()).isZero();
                assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-14");
                assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("1");
                assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7")).isEqualTo("0");
            } finally {
                ServicePipeline.unlock(held, 7);
            }
        }
    }

    private RankingWeekCloseService delayedClose() {
        return new RankingWeekCloseService(connections, snapshotService, Clock.fixed(THREE_WEEKS_LATER, ZoneOffset.UTC));
    }

    private void assertBadge(String code) throws Exception {
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code=? AND earned_at IS NOT NULL", code))
                .isEqualTo("1");
    }

    private void seedRanking(int userId, int tier, long distance, Integer pace) throws Exception {
        sql("INSERT INTO public.users(id,profile_completed,consent_granted,is_active,created_at) VALUES (?,true,true,true,now())", userId);
        sql("INSERT INTO public.rankings(user_id,week_start,tier,distance_m,best_1km_pace,updated_at) VALUES (?, '2026-09-14', ?, ?, ?, ?)",
                userId, tier, distance, pace, Timestamp.from(DEFAULT_NOW));
    }

    private void seedRun(long id, int userId, String endedAt, BigDecimal distance, Integer pace) throws Exception {
        sql("INSERT INTO public.run_sessions(id,run_uuid,user_id,run_type,status,ended_at) VALUES (?,?,?,'DAILY','COMPLETED',?)",
                id, UUID.randomUUID(), userId, Timestamp.from(Instant.parse(endedAt)));
        sql("INSERT INTO public.run_results(run_session_id,distance_m,elapsed_s,duration_s,best_1km_pace,report_json,processed_at) VALUES (?,?,1,1,?, '{}'::jsonb,now())",
                id, distance, pace);
    }

    private void ensureRankingBadges() throws Exception {
        for (String code : new String[]{
                "WEEKLY_RANK_1ST_DISTANCE", "WEEKLY_RANK_TOP10_DISTANCE",
                "WEEKLY_RANK_1ST_PACE", "WEEKLY_RANK_TOP10_PACE",
                "TIER_REACHED_2", "TIER_REACHED_3", "TIER_REACHED_4", "TIER_REACHED_5"}) {
            sql("INSERT INTO public.badges(badge_code,category,name,description,criteria_type,criteria_params) VALUES (?, 'WEEKLY_RANKING', ?, ?, 'TEST', '{}'::jsonb) ON CONFLICT DO NOTHING",
                    code, code, code);
        }
    }

    private String scalar(String query, Object... values) throws Exception {
        try (Connection connection = connections.open()) {
            return ServicePipeline.scalar(connection, query, values);
        }
    }

    private void sql(String query, Object... values) throws Exception {
        try (Connection connection = connections.open()) {
            ServicePipeline.execute(connection, query, values);
        }
    }

    private void resetFixture() throws Exception {
        try (Connection connection = connections.open()) {
            ServicePipeline.execute(connection, "TRUNCATE public.rankings,public.users RESTART IDENTITY CASCADE");
            ServicePipeline.execute(connection,
                    "INSERT INTO public.users(id,profile_completed,consent_granted,is_active,created_at) VALUES (7,true,true,true,now())");
            ServicePipeline.execute(connection, "INSERT INTO public.rankings(user_id,week_start,tier,distance_m,best_1km_pace,updated_at) VALUES (7,'2026-09-14',1,0,NULL,?)",
                    Timestamp.from(DEFAULT_NOW));
        }
    }

    private void executeResource(Connection connection, String name) throws Exception {
        try (var input = getClass().getResourceAsStream(name)) {
            String content = new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
            try (var statement = connection.createStatement()) {
                statement.execute(content);
            }
        }
    }
}

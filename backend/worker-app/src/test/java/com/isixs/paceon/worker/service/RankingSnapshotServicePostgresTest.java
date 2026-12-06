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

/** PostgreSQL coverage for ranking aggregation and stale snapshot protection. */
@EnabledIfEnvironmentVariable(named="PACEON_SERVICE_TEST_JDBC_URL", matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/paceon_worker_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RankingSnapshotServicePostgresTest {

    private ServicePipeline.Connections connections;
    private RankingSnapshotService service;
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
        service = new RankingSnapshotService(Clock.fixed(
                Instant.parse("2026-09-20T15:05:00Z"), ZoneOffset.UTC));
        weekClose = new RankingWeekCloseService(connections, service, Clock.fixed(
                Instant.parse("2026-09-20T15:05:00Z"), ZoneOffset.UTC));
        seedRankingBadges();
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
            ServicePipeline.execute(connection, "INSERT INTO public.users(id,profile_completed,consent_granted,is_active,created_at) VALUES (7,true,true,true,now())");
            ServicePipeline.execute(connection, "INSERT INTO public.rankings(user_id,week_start,tier,distance_m,best_1km_pace,updated_at) VALUES (7,'2026-09-14',2,0,NULL,?)", Timestamp.from(Instant.parse("2026-09-20T13:00:00Z")));
        }
    }

    @Test
    void recomputesOnlyCurrentWeekDailyCompletedRunsAndMinimumBestPace() throws Exception {
        seedRun(101, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("3000.0"), 310);
        seedRun(102, "DAILY", "COMPLETED", "2026-09-16T01:00:00Z", new BigDecimal("2500.0"), 299);
        seedRun(103, "DAILY", "COMPLETED", "2026-09-17T01:00:00Z", new BigDecimal("1000.0"), null);
        seedRun(104, "TEST_12MIN", "COMPLETED", "2026-09-17T01:00:00Z", new BigDecimal("9000.0"), 200);
        seedRun(105, "DAILY", "FAILED", "2026-09-18T01:00:00Z", new BigDecimal("9000.0"), 100);
        seedRun(106, "DAILY", "COMPLETED", "2026-09-13T14:59:59Z", new BigDecimal("7000.0"), 100);

        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            assertThat(service.recompute(connection, 7)).isTrue();
            connection.commit();
        }

        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("6500");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("299");
    }

    @Test
    void roundsOnlyTheWeeklyDecimalSumUsingHalfUp() throws Exception {
        seedRun(101, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("1000.4"), null);
        seedRun(102, "DAILY", "COMPLETED", "2026-09-16T01:00:00Z", new BigDecimal("2000.1"), null);
        recompute();
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("3001");

        sql("UPDATE public.run_results SET distance_m=? WHERE run_session_id=101", new BigDecimal("1000.2"));
        sql("UPDATE public.run_results SET distance_m=? WHERE run_session_id=102", new BigDecimal("2000.2"));
        recompute();
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("3000");
    }

    @Test
    void createsInitialTierOneSnapshotFromTheCurrentWeekAggregate() throws Exception {
        removeRanking();
        seedRun(101, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("1000.4"), 310);
        seedRun(102, "DAILY", "COMPLETED", "2026-09-16T01:00:00Z", new BigDecimal("2000.1"), 299);

        recompute();

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-14");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("1");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("3001");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("299");
    }

    @Test
    void createsInitialSnapshotForLatestEligibleWeekOnly() throws Exception {
        removeRanking();
        seedRun(101, "DAILY", "COMPLETED", "2026-09-10T01:00:00Z", new BigDecimal("900.0"), 320);
        seedRun(102, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("1000.4"), 310);

        recompute();

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-14");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("1000");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("310");
    }

    @Test
    void createsInitialSnapshotUsingLatestEligibleDailyWeekAtSundayBoundary() throws Exception {
        removeRanking();
        seedRun(101, "DAILY", "COMPLETED", "2026-09-20T14:55:00Z", new BigDecimal("700.0"), null);

        recompute();

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-14");
    }

    @Test
    void createsInitialSnapshotUsingMondayKstWeekBoundary() throws Exception {
        removeRanking();
        seedRun(101, "DAILY", "COMPLETED", "2026-09-20T15:05:00Z", new BigDecimal("700.0"), null);

        recompute();

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-21");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("1");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("700");
    }

    @Test
    void createsInitialSnapshotWhenCurrentWeekHasNoPaceCandidate() throws Exception {
        removeRanking();
        seedRun(101, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("700.0"), null);

        recompute();

        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("1");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("700");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isNull();
    }

    @Test
    void doesNotCreateInitialSnapshotWithoutCurrentWeekDailyCompletedRun() throws Exception {
        removeRanking();
        seedRun(101, "TEST_12MIN", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("700.0"), 299);
        seedRun(102, "DAILY", "FAILED", "2026-09-16T01:00:00Z", new BigDecimal("2000.0"), 300);

        assertThat(recomputeResult()).isFalse();
        assertThat(scalar("SELECT count(*) FROM public.rankings WHERE user_id=7")).isEqualTo("0");
    }

    @Test
    void existingSnapshotWeekIsUsedWhenPastWeekDataIsReprocessed() throws Exception {
        seedRun(101, "DAILY", "COMPLETED", "2026-09-13T14:55:00Z", new BigDecimal("700.0"), 299);
        seedRun(102, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("1200.0"), 280);

        recompute();

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-14");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("1200");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("280");
    }

    @Test
    void preservesEntireSnapshotWhenNewerWeekDataExistsBeforeWeekClose() throws Exception {
        sql("UPDATE public.rankings SET distance_m=1234,best_1km_pace=280 WHERE user_id=7");
        String snapshotBefore = scalar("SELECT row_to_json(r)::text FROM public.rankings r WHERE user_id=7");
        // Monday 00:00 KST: the stored week has no remaining source runs.
        seedRun(101, "DAILY", "COMPLETED", "2026-09-20T15:00:00Z", new BigDecimal("700.0"), 299);

        assertThat(recomputeResult()).isFalse();
        assertThat(scalar("SELECT row_to_json(r)::text FROM public.rankings r WHERE user_id=7")).isEqualTo(snapshotBefore);

        // Even changed source data in the stored week must wait for week-close.
        seedRun(102, "DAILY", "COMPLETED", "2026-09-20T14:59:59Z", new BigDecimal("2100.0"), 270);
        assertThat(recomputeResult()).isFalse();
        assertThat(scalar("SELECT row_to_json(r)::text FROM public.rankings r WHERE user_id=7")).isEqualTo(snapshotBefore);
    }

    @Test
    void recomputesCurrentWeekAfterCurrentWeekRunCorrection() throws Exception {
        sql("UPDATE public.rankings SET week_start='2026-09-21' WHERE user_id=7");
        seedRun(101, "DAILY", "COMPLETED", "2026-09-20T15:00:00Z", new BigDecimal("1000.4"), 310);
        seedRun(102, "DAILY", "COMPLETED", "2026-09-21T01:00:00Z", new BigDecimal("2000.1"), 299);
        recompute();
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("3001");

        sql("UPDATE public.run_results SET distance_m=?,best_1km_pace=280 WHERE run_session_id=102", new BigDecimal("2200.2"));
        recompute();

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-21");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("2");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("3201");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("280");
    }

    @Test
    void recomputeReflectsCorrectionsAndNullBestPaceWithoutIncrementalDelta() throws Exception {
        seedRun(101, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("3000.0"), 310);
        seedRun(102, "DAILY", "COMPLETED", "2026-09-16T01:00:00Z", new BigDecimal("2500.0"), 299);
        recompute();
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("5500");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("299");

        sql("UPDATE public.run_results SET distance_m=2400,best_1km_pace=NULL WHERE run_session_id=102");
        recompute();
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("5400");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("310");

        sql("UPDATE public.run_sessions SET status='FAILED' WHERE id=101");
        recompute();
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("2400");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isNull();
    }

    @Test
    void recomputesStoredPastWeekWhenOnlyThatWeeksEligibleRunsRemain() throws Exception {
        seedRun(101, "DAILY", "COMPLETED", "2026-09-15T01:00:00Z", new BigDecimal("2100.0"), 270);
        // Newer TEST/FAILED runs and a DAILY without a result are not eligible.
        seedRun(102, "TEST_12MIN", "COMPLETED", "2026-09-21T01:00:00Z", new BigDecimal("9000.0"), 200);
        seedRun(103, "DAILY", "FAILED", "2026-09-21T02:00:00Z", new BigDecimal("9000.0"), 200);
        seedRun(104, "DAILY", "COMPLETED", "2026-09-21T03:00:00Z", new BigDecimal("9000.0"), 200);
        sql("DELETE FROM public.run_results WHERE run_session_id=104");
        sql("UPDATE public.rankings SET distance_m=1234,best_1km_pace=280 WHERE user_id=7");

        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            assertThat(service.recompute(connection, 7)).isTrue();
            connection.commit();
        }

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-14");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("2");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("2100");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isEqualTo("270");
    }

    @Test
    void closesPreviousWeekAwardsBadgesAdvancesTierAndRecomputesNewWeek() throws Exception {
        seedRun(102, "DAILY", "COMPLETED", "2026-09-21T01:00:00Z", new BigDecimal("700.0"), null);
        sql("UPDATE public.rankings SET tier=1,distance_m=10000,best_1km_pace=280 WHERE user_id=7");

        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-21");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("2");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("700");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isNull();
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND earned_at IS NOT NULL"))
                .isEqualTo("5");

        assertThat(weekClose.closePreviousWeek()).isZero();
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND earned_at IS NOT NULL"))
                .isEqualTo("5");
    }

    @Test
    void closesPreviousWeekWithNoNewRunsToZeroAndLeavesPaceNull() throws Exception {
        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-09-21");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("1");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("0");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isNull();
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code LIKE 'TIER_REACHED_%'"))
                .isEqualTo("0");
    }

    @Test
    void tiedDistanceFirstIncludesBothUsersButMissingPaceGetsNoPaceBadge() throws Exception {
        sql("INSERT INTO public.users(id,profile_completed,consent_granted,is_active,created_at) VALUES (8,true,true,true,now())");
        sql("INSERT INTO public.rankings(user_id,week_start,tier,distance_m,best_1km_pace,updated_at) VALUES (8,'2026-09-14',2,1000,NULL,?)",
                Timestamp.from(Instant.parse("2026-09-20T13:00:00Z")));
        sql("UPDATE public.rankings SET distance_m=1000 WHERE user_id=7");

        assertThat(weekClose.closePreviousWeek()).isEqualTo(2);

        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE earned_at IS NOT NULL AND badge_code LIKE 'WEEKLY_RANK_%_DISTANCE'"))
                .isEqualTo("4");
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE earned_at IS NOT NULL AND badge_code LIKE 'WEEKLY_RANK_%_PACE'"))
                .isEqualTo("0");
    }

    @Test
    void closesMultipleStaleWeeksSequentiallyAndRecomputesEachNextWeek() throws Exception {
        sql("UPDATE public.rankings SET week_start='2026-09-21',tier=1,distance_m=0,best_1km_pace=NULL WHERE user_id=7");
        seedRun(101, "DAILY", "COMPLETED", "2026-09-29T01:00:00Z", new BigDecimal("35000.0"), null);
        RankingWeekCloseService delayedWeekClose = new RankingWeekCloseService(connections, service, Clock.fixed(
                Instant.parse("2026-10-12T00:05:00Z"), ZoneOffset.UTC));

        assertThat(delayedWeekClose.closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-10-12");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("3");
        assertThat(scalar("SELECT distance_m FROM public.rankings WHERE user_id=7")).isEqualTo("0");
        assertThat(scalar("SELECT best_1km_pace FROM public.rankings WHERE user_id=7")).isNull();
    }

    @Test
    void closesThreeEmptyStaleWeeksWithOneStepDemotionPerWeek() throws Exception {
        sql("UPDATE public.rankings SET week_start='2026-09-21',tier=5,distance_m=0,best_1km_pace=NULL WHERE user_id=7");
        RankingWeekCloseService delayedWeekClose = new RankingWeekCloseService(connections, service, Clock.fixed(
                Instant.parse("2026-10-12T00:05:00Z"), ZoneOffset.UTC));

        assertThat(delayedWeekClose.closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT week_start FROM public.rankings WHERE user_id=7")).isEqualTo("2026-10-12");
        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("2");
    }

    @Test
    void multiStepPromotionAwardsEveryTierReachedBadge() throws Exception {
        sql("UPDATE public.rankings SET tier=1,distance_m=35000,best_1km_pace=NULL WHERE user_id=7");

        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("4");
        for (String code : new String[]{"TIER_REACHED_2", "TIER_REACHED_3", "TIER_REACHED_4"}) {
            assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code=? AND earned_at IS NOT NULL", code))
                    .isEqualTo("1");
        }
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code='TIER_REACHED_5'"))
                .isEqualTo("0");

        sql("UPDATE public.rankings SET week_start='2026-09-14',tier=1,distance_m=35000 WHERE user_id=7");
        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);
        for (String code : new String[]{"TIER_REACHED_2", "TIER_REACHED_3", "TIER_REACHED_4"}) {
            assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code=? AND earned_at IS NOT NULL", code))
                    .isEqualTo("1");
        }
    }

    @Test
    void promotionFromTierTwoAwardsTierThreeThroughFiveBadges() throws Exception {
        sql("UPDATE public.rankings SET tier=2,distance_m=45000,best_1km_pace=NULL WHERE user_id=7");

        assertThat(weekClose.closePreviousWeek()).isEqualTo(1);

        assertThat(scalar("SELECT tier FROM public.rankings WHERE user_id=7")).isEqualTo("5");
        for (String code : new String[]{"TIER_REACHED_3", "TIER_REACHED_4", "TIER_REACHED_5"}) {
            assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code=? AND earned_at IS NOT NULL", code))
                    .isEqualTo("1");
        }
        assertThat(scalar("SELECT count(*) FROM public.user_badges WHERE user_id=7 AND badge_code='TIER_REACHED_2'"))
                .isEqualTo("0");
    }

    private void recompute() throws Exception {
        assertThat(recomputeResult()).isTrue();
    }

    private boolean recomputeResult() throws Exception {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            boolean result = service.recompute(connection, 7);
            connection.commit();
            return result;
        }
    }

    private void removeRanking() throws Exception {
        sql("DELETE FROM public.rankings WHERE user_id=7");
    }

    private void seedRankingBadges() throws Exception {
        for (String code : new String[]{
                "WEEKLY_RANK_1ST_DISTANCE", "WEEKLY_RANK_TOP10_DISTANCE",
                "WEEKLY_RANK_1ST_PACE", "WEEKLY_RANK_TOP10_PACE",
                "TIER_REACHED_2", "TIER_REACHED_3", "TIER_REACHED_4", "TIER_REACHED_5"
        }) {
            sql("INSERT INTO public.badges(badge_code,category,name,description,criteria_type,criteria_params) VALUES (?, 'WEEKLY_RANKING', ?, ?, 'WEEKLY_RANK_POSITION', '{}'::jsonb) ON CONFLICT DO NOTHING",
                    code, code, code);
        }
    }

    private void seedRun(long id, String type, String status, String endedAt, BigDecimal distance, Integer bestPace) throws Exception {
        seedRun(7, id, type, status, endedAt, distance, bestPace);
    }

    private void seedRun(int userId, long id, String type, String status, String endedAt, BigDecimal distance, Integer bestPace) throws Exception {
        sql("INSERT INTO public.run_sessions(id,run_uuid,user_id,run_type,status,ended_at) VALUES (?,?,?,?,?,?)",
                id, UUID.randomUUID(), userId, type, status, Timestamp.from(Instant.parse(endedAt)));
        sql("INSERT INTO public.run_results(run_session_id,distance_m,elapsed_s,duration_s,best_1km_pace,report_json,processed_at) VALUES (?,?,1,1,?, '{}'::jsonb,now())",
                id, distance, bestPace);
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

    private void executeResource(Connection connection, String name) throws Exception {
        try (var input = getClass().getResourceAsStream(name)) {
            String content = new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
            try (var statement = connection.createStatement()) {
                statement.execute(content);
            }
        }
    }
}

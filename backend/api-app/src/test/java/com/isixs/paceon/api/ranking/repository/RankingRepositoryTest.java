package com.isixs.paceon.api.ranking.repository;

import com.isixs.paceon.domain.ranking.entity.Ranking;
import com.isixs.paceon.domain.ranking.repository.RankingRepository;
import com.isixs.paceon.domain.ranking.repository.RankingRow;
import com.isixs.paceon.domain.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class RankingRepositoryTest {
    private static final LocalDate WEEK = LocalDate.of(2026, 9, 14);
    @Autowired EntityManager entities;
    @Autowired RankingRepository rankings;

    @Test
    void distanceUsesCompetitionRanksJoinsNicknameAndFiltersWeekAndTier() {
        int first = seed("First", WEEK, 2, 10000, null);
        int second = seed("Second", WEEK, 2, 9000, 310);
        int third = seed("Third", WEEK, 2, 9000, 299);
        int fourth = seed("Fourth", WEEK, 2, 8000, 280);
        seed("Tier3", WEEK, 3, 99999, 200);
        seed("Past", WEEK.minusWeeks(1), 2, 99999, 200);

        List<RankingRow> rows = query("DISTANCE", first);

        assertThat(rows).extracting(RankingRow::getUserId).containsExactly(first, second, third, fourth);
        assertThat(rows).extracting(RankingRow::getRank).containsExactly(1L, 2L, 2L, 4L);
        assertThat(rows).extracting(RankingRow::getNickname).containsExactly("First", "Second", "Third", "Fourth");
        assertThat(rows.get(0).getBest1KmPace()).isNull();
    }

    @Test
    void paceExcludesNullAndUsesOnlyPaceForCompetitionRank() {
        int missingPace = seed("NoPace", WEEK, 2, 99999, null);
        int first = seed("Fast", WEEK, 2, 100, 280);
        int second = seed("TieA", WEEK, 2, 200, 299);
        int third = seed("TieB", WEEK, 2, 9000, 299);
        int fourth = seed("Slow", WEEK, 2, 90000, 310);

        List<RankingRow> rows = query("PACE", missingPace);

        assertThat(rows).extracting(RankingRow::getUserId).containsExactly(first, second, third, fourth);
        assertThat(rows).extracting(RankingRow::getRank).containsExactly(1L, 2L, 2L, 4L);
        assertThat(rows).extracting(RankingRow::getBest1KmPace).containsExactly(280, 299, 299, 310);
    }

    @Test
    void queryReturnsOnlyTopHundredAndFiveRowsAroundViewerOutsideTop() {
        List<Integer> users = seedMany(110, false);
        List<RankingRow> rows = query("DISTANCE", users.get(105));

        assertThat(rows).hasSize(105);
        assertThat(rows.subList(0, 100)).extracting(RankingRow::getDisplayPosition)
                .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, 100).boxed().toList());
        assertThat(rows.subList(100, 105)).extracting(RankingRow::getDisplayPosition)
                .containsExactly(104L, 105L, 106L, 107L, 108L);
        assertThat(rows.get(102).getUserId()).isEqualTo(users.get(105));
    }

    @Test
    void allUsersWithRankOneRemainInTopEvenWhenDisplayPositionExceedsHundred() {
        List<Integer> users = seedMany(110, true);
        List<RankingRow> rows = query("DISTANCE", users.get(105));

        assertThat(rows).hasSize(110).allSatisfy(row -> assertThat(row.getRank()).isEqualTo(1L));
        assertThat(rows.subList(100, 110)).extracting(RankingRow::getUserId)
                .containsExactlyElementsOf(users.subList(100, 110));
    }

    @Test
    void allUsersTiedAtRankHundredAreIncludedButFollowingRankIsExcluded() {
        List<Integer> users = new ArrayList<>();
        for (int i = 1; i <= 99; i++) users.add(seed("Run" + i, WEEK, 2, 20_000 - i, 300));
        int rankHundredA = seed("Run100", WEEK, 2, 1_000, 300);
        int rankHundredB = seed("Run101", WEEK, 2, 1_000, 300);
        int rankHundredC = seed("Run102", WEEK, 2, 1_000, 300);
        int rank103 = seed("Run103", WEEK, 2, 999, 300);

        List<RankingRow> rows = query("DISTANCE", rankHundredA);

        assertThat(rows).extracting(RankingRow::getUserId)
                .contains(rankHundredA, rankHundredB, rankHundredC)
                .doesNotContain(rank103);
        assertThat(rows.stream().filter(row -> row.getRank() == 100L)).hasSize(3);
    }

    @Test
    void lastViewerHasOnlyTwoPrecedingNeighborsAndNoFollowingRows() {
        List<Integer> users = seedMany(110, false);
        List<RankingRow> rows = query("DISTANCE", users.get(109));

        assertThat(rows).hasSize(103);
        assertThat(rows.subList(100, 103)).extracting(RankingRow::getDisplayPosition)
                .containsExactly(108L, 109L, 110L);
    }

    @Test
    void emptySelectedTierAndNoPaceCandidatesReturnEmptyLists() {
        int viewer = seed("NoPace", WEEK, 2, 700, null);
        assertThat(query("PACE", viewer)).isEmpty();
        assertThat(rankings.findWeeklyEntries(WEEK, WEEK.atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant(),
                WEEK.plusWeeks(1).atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant(), 5, "DISTANCE", viewer)).isEmpty();
    }

    @Test
    void distanceTieUsesLatestEligibleRunEndBeforeUserId() {
        int firstUser = seed("First", WEEK, 2, 9000, 300);
        int secondUser = seed("Second", WEEK, 2, 9000, 300);
        seedRun(firstUser, 901L, Instant.parse("2026-09-15T10:00:00Z"), 300);
        seedRun(firstUser, 902L, Instant.parse("2026-09-16T10:00:00Z"), 300);
        seedRun(secondUser, 903L, Instant.parse("2026-09-15T11:00:00Z"), 300);

        List<RankingRow> rows = query("DISTANCE", firstUser);

        assertThat(rows).extracting(RankingRow::getUserId).containsExactly(secondUser, firstUser);
        assertThat(rows).extracting(RankingRow::getRank).containsExactly(1L, 1L);
    }

    @Test
    void paceTieUsesEarliestRunWithStoredPaceAndIgnoresRawValues() {
        int firstUser = seed("First", WEEK, 2, 1000, 300);
        int secondUser = seed("Second", WEEK, 2, 1000, 300);
        seedRun(firstUser, 911L, Instant.parse("2026-09-16T10:00:00Z"), 300);
        seedRun(firstUser, 912L, Instant.parse("2026-09-17T10:00:00Z"), 300);
        seedRun(secondUser, 913L, Instant.parse("2026-09-15T11:00:00Z"), 300);

        List<RankingRow> rows = query("PACE", firstUser);

        assertThat(rows).extracting(RankingRow::getUserId).containsExactly(secondUser, firstUser);
        assertThat(rows).extracting(RankingRow::getRank).containsExactly(1L, 1L);
    }

    @Test
    void equalReachedTimeFallsBackToUserIdAndMissingReachedTimeIsLast() {
        int firstUser = seed("First", WEEK, 2, 9000, 300);
        int secondUser = seed("Second", WEEK, 2, 9000, 300);
        int missingTimeUser = seed("Missing", WEEK, 2, 9000, 300);
        Instant sameTime = Instant.parse("2026-09-15T12:00:00Z");
        seedRun(firstUser, 921L, sameTime, 300);
        seedRun(secondUser, 922L, sameTime, 300);

        List<RankingRow> rows = query("DISTANCE", firstUser);

        assertThat(rows).extracting(RankingRow::getUserId)
                .containsExactly(firstUser, secondUser, missingTimeUser);
        assertThat(rows).extracting(RankingRow::getRank).containsExactly(1L, 1L, 1L);
    }

    private List<Integer> seedMany(int count, boolean tied) {
        List<Integer> users = new ArrayList<>();
        for (int i = 1; i <= count; i++) users.add(seed("Run" + i, WEEK, 2, tied ? 1000 : 20000 - i, 300));
        return users;
    }

    private int seed(String nickname, LocalDate week, int tier, long distance, Integer pace) {
        User user = User.createGoogleUser(UUID.randomUUID().toString(), Instant.parse("2026-09-01T00:00:00Z"));
        user.changeNickname(nickname);
        entities.persist(user);
        entities.persist(Ranking.create(user.getId(), week, (short) tier, distance, pace,
                Instant.parse("2026-09-18T00:00:00Z")));
        return user.getId();
    }

    private void seedRun(int userId, long sessionId, Instant endedAt, int pace) {
        entities.createNativeQuery("""
                INSERT INTO run_sessions(id, user_id, run_uuid, run_type, status, ended_at, created_at)
                VALUES (:id, :userId, :runUuid, 'DAILY', 'COMPLETED', :endedAt, :createdAt)
                """)
                .setParameter("id", sessionId)
                .setParameter("userId", userId)
                .setParameter("runUuid", UUID.randomUUID())
                .setParameter("endedAt", endedAt)
                .setParameter("createdAt", endedAt)
                .executeUpdate();
        entities.createNativeQuery("""
                INSERT INTO run_results(run_session_id, distance_m, elapsed_s, duration_s,
                                        best_1km_pace, report_json, processed_at)
                VALUES (:sessionId, :distance, 1, 1, :pace, CAST('{}' AS JSON), :processedAt)
                """)
                .setParameter("sessionId", sessionId)
                .setParameter("distance", new BigDecimal("1000.0"))
                .setParameter("pace", pace)
                .setParameter("processedAt", endedAt)
                .executeUpdate();
    }

    private List<RankingRow> query(String metric, int viewer) {
        entities.flush();
        entities.clear();
        return rankings.findWeeklyEntries(WEEK, WEEK.atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant(),
                WEEK.plusWeeks(1).atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant(), 2, metric, viewer);
    }
}

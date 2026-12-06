package com.isixs.paceon.api.ranking.service;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.api.ranking.dto.RankingEntry;
import com.isixs.paceon.api.ranking.dto.RankingMetric;
import com.isixs.paceon.domain.ranking.entity.Ranking;
import com.isixs.paceon.domain.ranking.repository.RankingRepository;
import com.isixs.paceon.domain.ranking.repository.RankingRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WeeklyRankingServiceTest {
    private static final LocalDate WEEK = LocalDate.of(2026, 9, 14);
    private final RankingRepository rankings = mock(RankingRepository.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final WeeklyRankingService service = new WeeklyRankingService(rankings, currentUser);

    @BeforeEach
    void setUp() {
        when(currentUser.currentUserId()).thenReturn(106);
        when(rankings.findById(106)).thenReturn(Optional.of(Ranking.create(106, WEEK, (short) 2,
                1000, 300, Instant.parse("2026-09-15T00:00:00Z"))));
    }

    @Test
    void usesOwnSnapshotWeekAndTierAndKeepsMeOutsideTopWithFiveNeighbors() {
        List<RankingRow> rows = IntStream.rangeClosed(1, 108).filter(i -> i <= 100 || i >= 104)
                .mapToObj(i -> row(i, i, i)).toList();
        when(rankings.findWeeklyEntries(any(), any(), any(), eq(2), eq("DISTANCE"), eq(106))).thenReturn(rows);

        var result = service.getCurrent(RankingMetric.DISTANCE, null);

        assertThat(result.weekStart()).isEqualTo(Instant.parse("2026-09-13T15:00:00Z"));
        assertThat(result.weekEnd()).isEqualTo(Instant.parse("2026-09-20T15:00:00Z"));
        assertThat(result.selectedTier()).isEqualTo(2);
        assertThat(result.myTier()).isEqualTo(2);
        assertThat(result.top()).hasSize(100).noneMatch(RankingEntry::isMe);
        assertThat(result.me().rank()).isEqualTo(106);
        assertThat(result.me().isMe()).isTrue();
        assertThat(result.neighbors()).extracting(RankingEntry::rank).containsExactly(104L, 105L, 106L, 107L, 108L);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5})
    void firstAndLastViewerKeepMeInTopAndInTruncatedNeighbors(int position) {
        List<RankingRow> rows = IntStream.rangeClosed(1, 5)
                .mapToObj(i -> row(i == position ? 106 : i, i, i)).toList();
        when(rankings.findWeeklyEntries(any(), any(), any(), eq(2), eq("DISTANCE"), eq(106))).thenReturn(rows);

        var result = service.getCurrent(RankingMetric.DISTANCE, null);

        assertThat(result.top()).contains(result.me());
        assertThat(result.neighbors()).hasSize(3).contains(result.me());
        assertThat(result.neighbors()).extracting(RankingEntry::rank)
                .containsExactlyElementsOf(position == 1 ? List.of(1L, 2L, 3L) : List.of(3L, 4L, 5L));
    }

    @Test
    void topIncludesRankHundredEvenWhenItsDisplayPositionIsBeyondHundred() {
        RankingRow rankHundred = row(200, 100, 102);
        RankingRow rankOneHundredThree = row(201, 103, 103);
        when(rankings.findWeeklyEntries(any(), any(), any(), eq(2), eq("DISTANCE"), eq(106)))
                .thenReturn(List.of(rankHundred, rankOneHundredThree));

        var result = service.getCurrent(RankingMetric.DISTANCE, null);

        assertThat(result.top()).extracting(RankingEntry::rank).containsExactly(100L);
    }

    @Test
    void otherTierKeepsMyTierAndReturnsNoMeOrNeighbors() {
        RankingRow other = row(20, 1, 1);
        when(rankings.findWeeklyEntries(any(), any(), any(), eq(3), eq("PACE"), eq(106))).thenReturn(List.of(other));

        var result = service.getCurrent(RankingMetric.PACE, 3);

        assertThat(result.selectedTier()).isEqualTo(3);
        assertThat(result.myTier()).isEqualTo(2);
        assertThat(result.metric()).isEqualTo(RankingMetric.PACE);
        assertThat(result.me()).isNull();
        assertThat(result.neighbors()).isEmpty();
        assertThat(result.top()).hasSize(1);
    }

    @Test
    void noPaceRecordHasNullMeAndEmptyNeighborsWithoutRejectingRequest() {
        RankingRow other = row(20, 1, 1);
        when(rankings.findWeeklyEntries(any(), any(), any(), eq(2), eq("PACE"), eq(106))).thenReturn(List.of(other));
        var result = service.getCurrent(RankingMetric.PACE, null);
        assertThat(result.me()).isNull();
        assertThat(result.neighbors()).isEmpty();
        assertThat(result.top()).hasSize(1);
    }

    @Test
    void missingRankingDoesNotInventATierEvenWhenTierIsExplicit() {
        when(rankings.findById(106)).thenReturn(Optional.empty());
        for (Integer tier : new Integer[]{null, 3}) {
            assertThatThrownBy(() -> service.getCurrent(RankingMetric.DISTANCE, tier))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.RANKING_NOT_READY));
        }
        verify(rankings, never()).findWeeklyEntries(any(), any(), any(), anyInt(), anyString(), anyInt());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 6})
    void invalidTierIsRejected(int tier) {
        assertThatThrownBy(() -> service.getCurrent(RankingMetric.DISTANCE, tier))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
        verifyNoInteractions(rankings);
    }

    private RankingRow row(int userId, long rank, long position) {
        RankingRow row = mock(RankingRow.class);
        when(row.getUserId()).thenReturn(userId);
        when(row.getRank()).thenReturn(rank);
        when(row.getDisplayPosition()).thenReturn(position);
        when(row.getNickname()).thenReturn("Run" + userId);
        when(row.getTier()).thenReturn((short) 2);
        when(row.getDistanceM()).thenReturn(1000L);
        when(row.getBest1KmPace()).thenReturn(300);
        return row;
    }
}

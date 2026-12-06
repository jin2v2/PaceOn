package com.isixs.paceon.api.ranking.service;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.api.ranking.dto.RankingEntry;
import com.isixs.paceon.api.ranking.dto.RankingMetric;
import com.isixs.paceon.api.ranking.dto.WeeklyRankingResponse;
import com.isixs.paceon.domain.ranking.entity.Ranking;
import com.isixs.paceon.domain.ranking.repository.RankingRepository;
import com.isixs.paceon.domain.ranking.repository.RankingRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.time.Instant;
import java.util.List;

@Service
public class WeeklyRankingService {
    private static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");
    private final RankingRepository rankings;
    private final CurrentUserProvider currentUser;

    public WeeklyRankingService(RankingRepository rankings, CurrentUserProvider currentUser) {
        this.rankings = rankings;
        this.currentUser = currentUser;
    }

    // Keep the viewer's week/tier and the ranked query on the same database snapshot.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WeeklyRankingResponse getCurrent(RankingMetric metric, Integer tier) {
        if (metric == null || (tier != null && (tier < 1 || tier > 5))) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        Integer userId = currentUser.currentUserId();
        Ranking own = rankings.findById(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.RANKING_NOT_READY));
        int selectedTier = tier == null ? own.getTier() : tier;
        Instant weekStartAt = own.getWeekStart().atStartOfDay(SERVICE_ZONE).toInstant();
        Instant weekEndAt = own.getWeekStart().plusWeeks(1).atStartOfDay(SERVICE_ZONE).toInstant();
        List<RankingRow> rows = rankings.findWeeklyEntries(
                own.getWeekStart(), weekStartAt, weekEndAt, selectedTier, metric.name(), userId);
        RankingRow ownRow = rows.stream().filter(row -> row.getUserId().equals(userId)).findFirst().orElse(null);
        List<RankingEntry> top = rows.stream().filter(row -> row.getRank() <= 100)
                .map(row -> RankingEntry.from(row, userId)).toList();
        List<RankingEntry> neighbors = ownRow == null ? List.of() : rows.stream()
                .filter(row -> row.getDisplayPosition() >= ownRow.getDisplayPosition() - 2
                        && row.getDisplayPosition() <= ownRow.getDisplayPosition() + 2)
                .map(row -> RankingEntry.from(row, userId)).toList();
        return new WeeklyRankingResponse(
                own.getWeekStart().atStartOfDay(SERVICE_ZONE).toInstant(),
                own.getWeekStart().plusWeeks(1).atStartOfDay(SERVICE_ZONE).toInstant(),
                metric, selectedTier, own.getTier(), top,
                ownRow == null ? null : RankingEntry.from(ownRow, userId), neighbors);
    }
}

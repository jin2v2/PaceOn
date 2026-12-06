package com.isixs.paceon.api.ranking.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

public record WeeklyRankingResponse(
        @JsonProperty("week_start") Instant weekStart,
        @JsonProperty("week_end") Instant weekEnd,
        RankingMetric metric,
        @JsonProperty("selected_tier") int selectedTier,
        @JsonProperty("my_tier") int myTier,
        List<RankingEntry> top,
        RankingEntry me,
        List<RankingEntry> neighbors
) {}

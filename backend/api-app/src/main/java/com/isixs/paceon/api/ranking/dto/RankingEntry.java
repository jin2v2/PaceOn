package com.isixs.paceon.api.ranking.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.ranking.repository.RankingRow;

public record RankingEntry(
        long rank,
        String nickname,
        short tier,
        @JsonProperty("distance_m") long distanceM,
        @JsonProperty("best_1km_pace_s") Integer best1KmPaceS,
        @JsonProperty("is_me") boolean isMe
) {
    public static RankingEntry from(RankingRow row, Integer userId) {
        return new RankingEntry(row.getRank(), row.getNickname(), row.getTier(), row.getDistanceM(),
                row.getBest1KmPace(), row.getUserId().equals(userId));
    }
}

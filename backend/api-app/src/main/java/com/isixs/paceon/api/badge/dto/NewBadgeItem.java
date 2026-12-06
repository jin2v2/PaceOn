package com.isixs.paceon.api.badge.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record NewBadgeItem(
        @JsonProperty("badge_code")
        String badgeCode,

        String name,

        String category,

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @JsonProperty("earned_at")
        Instant earnedAt
) {
}

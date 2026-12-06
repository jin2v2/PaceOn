package com.isixs.paceon.api.badge.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record BadgeProgress(
        @JsonProperty("badge_code")
        String badgeCode,

        String category,

        String name,

        String description,

        @JsonProperty("criteria_type")
        String criteriaType,

        @JsonProperty("criteria_params")
        Map<String, Object> criteriaParams,

        @JsonProperty("current_value")
        long currentValue,

        boolean earned,

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @JsonProperty("earned_at")
        Instant earnedAt
) {
    public BadgeProgress {
        criteriaParams = Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(criteriaParams))
        );
    }
}

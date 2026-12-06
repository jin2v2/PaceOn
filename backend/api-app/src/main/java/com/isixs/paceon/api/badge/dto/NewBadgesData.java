package com.isixs.paceon.api.badge.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

public record NewBadgesData(
        @JsonProperty("run_id")
        UUID runId,

        List<NewBadgeItem> badges
) {
    public NewBadgesData {
        badges = List.copyOf(badges);
    }
}

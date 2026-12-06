package com.isixs.paceon.api.badge.service;

import java.util.Objects;
import java.util.UUID;

public record BadgeAwardCommand(
        UUID runId,
        Long runSessionId,
        Integer userId
) {
    public BadgeAwardCommand {
        Objects.requireNonNull(runId);
        Objects.requireNonNull(userId);
        if (userId < 1) {
            throw new IllegalArgumentException("userId must be positive");
        }
        if (runSessionId != null && runSessionId < 1) {
            throw new IllegalArgumentException("runSessionId must be positive");
        }
    }
}

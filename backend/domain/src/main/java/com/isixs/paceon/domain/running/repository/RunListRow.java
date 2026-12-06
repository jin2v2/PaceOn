package com.isixs.paceon.domain.running.repository;

import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RunListRow(
        Long runSessionId,
        UUID runId,
        RunType runType,
        RunStatus runStatus,
        Instant startedAt,
        Instant endedAt,
        Instant createdAt,
        Long resultRunSessionId,
        BigDecimal distanceM,
        Integer durationS,
        Integer averagePaceSecondsPerKm,
        Short averageHeartRateBpm
) {
    public boolean hasResult() {
        return resultRunSessionId != null;
    }
}

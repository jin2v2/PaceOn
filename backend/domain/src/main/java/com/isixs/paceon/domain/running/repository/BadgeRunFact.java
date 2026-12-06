package com.isixs.paceon.domain.running.repository;

import com.isixs.paceon.domain.running.type.RunType;

import java.math.BigDecimal;
import java.time.Instant;

public record BadgeRunFact(
        Long runSessionId,
        BigDecimal distanceM,
        RunType runType,
        Long prescriptionId,
        Instant startedAt,
        Instant endedAt
) {
}

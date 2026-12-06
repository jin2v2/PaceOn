package com.isixs.paceon.domain.running.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record WeeklyRunFact(
        Instant endedAt,
        BigDecimal distanceM,
        Integer durationS,
        Integer averagePaceSecondsPerKm
) {
    public WeeklyRunFact {
        Objects.requireNonNull(endedAt);
        Objects.requireNonNull(distanceM);
        Objects.requireNonNull(durationS);
    }
}

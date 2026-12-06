package com.isixs.paceon.domain.aicomment.repository;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * AI 코멘트의 "평소와 비교" 모수 한 건.
 *
 * <p>비교는 중앙값으로 하므로 정렬 가능한 원시값만 담는다. 심박은 없을 수 있다.
 */
public record RecentRunFact(
        BigDecimal distanceM,
        Integer averagePaceSecondsPerKm,
        Short averageHeartRateBpm,
        Instant endedAt
) {
}

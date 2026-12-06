package com.isixs.paceon.worker.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RankingWeekCloseServiceTest {

    @Test
    void weekStartUsesKstMondayBoundary() {
        assertThat(RankingWeekCloseService.weekStart(Instant.parse("2026-09-20T14:59:59Z")))
                .isEqualTo(java.time.LocalDate.of(2026, 9, 14));
        assertThat(RankingWeekCloseService.weekStart(Instant.parse("2026-09-20T15:00:00Z")))
                .isEqualTo(java.time.LocalDate.of(2026, 9, 21));
    }

    @Test
    void tierUsesDistancePromotionAndOneStepDemotion() {
        assertThat(RankingWeekCloseService.nextTier((short) 1, 35_000)).isEqualTo(4);
        assertThat(RankingWeekCloseService.nextTier((short) 5, 8_000)).isEqualTo(4);
        assertThat(RankingWeekCloseService.nextTier((short) 3, 25_000)).isEqualTo(3);
        assertThat(RankingWeekCloseService.nextTier((short) 5, 40_000)).isEqualTo(5);
        assertThat(RankingWeekCloseService.nextTier((short) 1, 50_000)).isEqualTo(5);
        assertThat(RankingWeekCloseService.nextTier((short) 1, 0)).isEqualTo(1);
    }
}

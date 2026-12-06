package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.api.badge.dto.BadgeListData;
import com.isixs.paceon.domain.badge.entity.Badge;
import com.isixs.paceon.domain.badge.entity.UserBadge;
import com.isixs.paceon.domain.badge.repository.BadgeRepository;
import com.isixs.paceon.domain.badge.repository.UserBadgeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class BadgeServiceTest {

    @Mock
    private BadgeRepository badgeRepository;

    @Mock
    private UserBadgeRepository userBadgeRepository;

    private BadgeService badgeService;

    @BeforeEach
    void setUp() {
        badgeService = new BadgeService(badgeRepository, userBadgeRepository);
    }

    @Test
    void returnsAllBadgesWithMissingProgressDefaultedToZero() {
        Badge firstRun = badge("FIRST_RUN", "RUN_COUNT", 1);
        Badge tenKilometers = badge("DISTANCE_10K", "TOTAL_DISTANCE_M", 10_000);
        given(userBadgeRepository.findByUserId(15)).willReturn(List.of());
        given(badgeRepository.findAllByOrderByCategoryAscBadgeCodeAsc())
                .willReturn(List.of(tenKilometers, firstRun));

        BadgeListData result = badgeService.list(15);

        assertThat(result.items()).hasSize(2);
        assertThat(result.items().get(0).badgeCode()).isEqualTo("DISTANCE_10K");
        assertThat(result.items().get(0).currentValue()).isZero();
        assertThat(result.items().get(0).earned()).isFalse();
        assertThat(result.items().get(0).earnedAt()).isNull();
        assertThat(result.items().get(1).criteriaParams())
                .containsEntry("target_value", 1)
                .containsEntry("unit", "COUNT");
        verify(userBadgeRepository).findByUserId(15);
    }

    @Test
    void distinguishesInProgressAndEarnedBadges() {
        Instant earnedAt = Instant.parse("2026-09-18T01:02:03Z");
        Badge firstRun = badge("FIRST_RUN", "RUN_COUNT", 1);
        Badge tenKilometers = badge("DISTANCE_10K", "TOTAL_DISTANCE_M", 10_000);
        given(userBadgeRepository.findByUserId(15)).willReturn(List.of(
                UserBadge.create(15, "FIRST_RUN", 9001L, 1L, earnedAt),
                UserBadge.create(15, "DISTANCE_10K", null, 7_500L, null)
        ));
        given(badgeRepository.findAllByOrderByCategoryAscBadgeCodeAsc())
                .willReturn(List.of(firstRun, tenKilometers));

        BadgeListData result = badgeService.list(15);

        assertThat(result.items().get(0).currentValue()).isEqualTo(1L);
        assertThat(result.items().get(0).earned()).isTrue();
        assertThat(result.items().get(0).earnedAt()).isEqualTo(earnedAt);
        assertThat(result.items().get(1).currentValue()).isEqualTo(7_500L);
        assertThat(result.items().get(1).earned()).isFalse();
        assertThat(result.items().get(1).earnedAt()).isNull();
    }

    @Test
    void returnsEmptyItemsWhenBadgeCatalogIsEmpty() {
        given(userBadgeRepository.findByUserId(15)).willReturn(List.of());
        given(badgeRepository.findAllByOrderByCategoryAscBadgeCodeAsc()).willReturn(List.of());

        BadgeListData result = badgeService.list(15);

        assertThat(result.items()).isEmpty();
    }

    private Badge badge(String code, String criteriaType, int targetValue) {
        return Badge.create(
                code,
                "DISTANCE",
                code.equals("FIRST_RUN") ? "첫걸음" : "10km 달성",
                "설명",
                criteriaType,
                Map.of("target_value", targetValue, "unit", "COUNT")
        );
    }
}

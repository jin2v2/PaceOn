package com.isixs.paceon.api.badge.repository;

import com.isixs.paceon.domain.badge.entity.Badge;
import com.isixs.paceon.domain.badge.entity.UserBadge;
import com.isixs.paceon.domain.badge.repository.BadgeRepository;
import com.isixs.paceon.domain.badge.repository.NewBadgeView;
import com.isixs.paceon.domain.badge.repository.UserBadgeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class BadgeRepositoryTest {

    @Autowired
    private BadgeRepository badgeRepository;

    @Autowired
    private UserBadgeRepository userBadgeRepository;

    @Test
    void storesJsonCriteriaAndLoadsOnlyRequestedUsersProgress() {
        badgeRepository.saveAndFlush(Badge.create(
                "FIRST_RUN",
                "DISTANCE",
                "첫걸음",
                "첫 유효 러닝을 완료했어요.",
                "RUN_COUNT",
                Map.of("target_value", 1, "unit", "COUNT")
        ));
        userBadgeRepository.saveAllAndFlush(List.of(
                UserBadge.create(
                        15,
                        "FIRST_RUN",
                        9001L,
                        1L,
                        Instant.parse("2026-09-18T01:02:03Z")
                ),
                UserBadge.create(16, "FIRST_RUN", null, 0L, null)
        ));

        Badge storedBadge = badgeRepository.findById("FIRST_RUN").orElseThrow();
        List<UserBadge> currentUsersProgress = userBadgeRepository.findByUserId(15);

        assertThat(storedBadge.getCriteriaParams())
                .containsEntry("target_value", 1)
                .containsEntry("unit", "COUNT");
        assertThat(currentUsersProgress)
                .extracting(UserBadge::getUserId)
                .containsExactly(15);
        assertThat(currentUsersProgress.get(0).getEarnedAt())
                .isEqualTo(Instant.parse("2026-09-18T01:02:03Z"));
    }

    @Test
    void findsOnlyBadgesEarnedByRequestedUserAndRun() {
        badgeRepository.saveAllAndFlush(List.of(
                badge("FIRST_RUN", "첫걸음", "RUN"),
                badge("DISTANCE_10K", "10km 달성", "DISTANCE"),
                badge("IN_PROGRESS", "진행 중", "RUN"),
                badge("OTHER_RUN", "다른 러닝", "RUN")
        ));
        userBadgeRepository.saveAllAndFlush(List.of(
                UserBadge.create(
                        15,
                        "DISTANCE_10K",
                        9001L,
                        10_000L,
                        Instant.parse("2026-09-18T01:03:04Z")
                ),
                UserBadge.create(
                        15,
                        "FIRST_RUN",
                        9001L,
                        1L,
                        Instant.parse("2026-09-18T01:02:03Z")
                ),
                UserBadge.create(15, "IN_PROGRESS", 9001L, 3L, null),
                UserBadge.create(
                        15,
                        "OTHER_RUN",
                        9002L,
                        1L,
                        Instant.parse("2026-09-18T01:01:02Z")
                ),
                UserBadge.create(
                        16,
                        "FIRST_RUN",
                        9001L,
                        1L,
                        Instant.parse("2026-09-18T01:00:01Z")
                )
        ));

        List<NewBadgeView> result = userBadgeRepository
                .findEarnedByUserIdAndRunSessionId(15, 9001L);

        assertThat(result).hasSize(2);
        assertThat(result)
                .extracting(NewBadgeView::getBadgeCode)
                .containsExactly("FIRST_RUN", "DISTANCE_10K");
        assertThat(result.get(0).getName()).isEqualTo("첫걸음");
        assertThat(result.get(0).getCategory()).isEqualTo("RUN");
        assertThat(result.get(0).getEarnedAt())
                .isEqualTo(Instant.parse("2026-09-18T01:02:03Z"));
    }

    private Badge badge(String code, String name, String category) {
        return Badge.create(
                code,
                category,
                name,
                "설명",
                "RUN_COUNT",
                Map.of("target_value", 1, "unit", "COUNT")
        );
    }
}

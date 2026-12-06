package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.api.badge.dto.BadgeListData;
import com.isixs.paceon.api.badge.dto.BadgeProgress;
import com.isixs.paceon.domain.badge.entity.Badge;
import com.isixs.paceon.domain.badge.entity.UserBadge;
import com.isixs.paceon.domain.badge.repository.BadgeRepository;
import com.isixs.paceon.domain.badge.repository.UserBadgeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class BadgeService {

    private final BadgeRepository badgeRepository;
    private final UserBadgeRepository userBadgeRepository;

    public BadgeService(
            BadgeRepository badgeRepository,
            UserBadgeRepository userBadgeRepository
    ) {
        this.badgeRepository = badgeRepository;
        this.userBadgeRepository = userBadgeRepository;
    }

    @Transactional(readOnly = true)
    public BadgeListData list(Integer userId) {
        Objects.requireNonNull(userId);

        Map<String, UserBadge> progressByBadgeCode = userBadgeRepository
                .findByUserId(userId)
                .stream()
                .collect(Collectors.toUnmodifiableMap(
                        UserBadge::getBadgeCode,
                        Function.identity()
                ));

        return new BadgeListData(badgeRepository
                .findAllByOrderByCategoryAscBadgeCodeAsc()
                .stream()
                .map(badge -> progress(badge, progressByBadgeCode.get(badge.getBadgeCode())))
                .toList());
    }

    private BadgeProgress progress(Badge badge, UserBadge userBadge) {
        long currentValue = userBadge == null ? 0L : userBadge.getCurrentValue();
        Instant earnedAt = userBadge == null ? null : userBadge.getEarnedAt();
        return new BadgeProgress(
                badge.getBadgeCode(),
                badge.getCategory(),
                badge.getName(),
                badge.getDescription(),
                badge.getCriteriaType(),
                badge.getCriteriaParams(),
                currentValue,
                earnedAt != null,
                earnedAt
        );
    }
}

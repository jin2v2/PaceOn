package com.isixs.paceon.domain.badge.repository;

import com.isixs.paceon.domain.badge.entity.UserBadge;
import com.isixs.paceon.domain.badge.entity.UserBadgeId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface UserBadgeRepository extends JpaRepository<UserBadge, UserBadgeId> {

    List<UserBadge> findByUserId(Integer userId);

    @Query("""
            SELECT
                badge.badgeCode AS badgeCode,
                badge.name AS name,
                badge.category AS category,
                userBadge.earnedAt AS earnedAt
            FROM UserBadge userBadge, Badge badge
            WHERE badge.badgeCode = userBadge.badgeCode
              AND userBadge.userId = :userId
              AND userBadge.runSessionId = :runSessionId
              AND userBadge.earnedAt IS NOT NULL
            ORDER BY userBadge.earnedAt, badge.badgeCode
            """)
    List<NewBadgeView> findEarnedByUserIdAndRunSessionId(
            @Param("userId") Integer userId,
            @Param("runSessionId") Long runSessionId
    );
}

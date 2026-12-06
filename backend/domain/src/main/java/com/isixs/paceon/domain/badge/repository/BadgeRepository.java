package com.isixs.paceon.domain.badge.repository;

import com.isixs.paceon.domain.badge.entity.Badge;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BadgeRepository extends JpaRepository<Badge, String> {

    List<Badge> findAllByOrderByCategoryAscBadgeCodeAsc();
}

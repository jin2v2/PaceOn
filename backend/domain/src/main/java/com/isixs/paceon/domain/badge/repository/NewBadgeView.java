package com.isixs.paceon.domain.badge.repository;

import java.time.Instant;

public interface NewBadgeView {

    String getBadgeCode();

    String getName();

    String getCategory();

    Instant getEarnedAt();
}

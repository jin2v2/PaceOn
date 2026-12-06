package com.isixs.paceon.api.badge.dto;

import java.util.List;

public record BadgeListData(List<BadgeProgress> items) {

    public BadgeListData {
        items = List.copyOf(items);
    }
}

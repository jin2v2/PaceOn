package com.isixs.paceon.api.badge.controller;

import com.isixs.paceon.api.badge.dto.BadgeListData;
import com.isixs.paceon.api.badge.dto.BadgeListResponseEnvelope;
import com.isixs.paceon.api.badge.service.BadgeService;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/badges")
public class BadgeController {

    private final BadgeService badgeService;
    private final CurrentUserProvider currentUserProvider;

    public BadgeController(
            BadgeService badgeService,
            CurrentUserProvider currentUserProvider
    ) {
        this.badgeService = badgeService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ResponseEntity<BadgeListResponseEnvelope> list() {
        Integer userId = currentUserProvider.currentUserId();
        BadgeListData data = badgeService.list(userId);
        return ResponseEntity.ok(new BadgeListResponseEnvelope(data));
    }
}

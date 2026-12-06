package com.isixs.paceon.api.badge.controller;

import com.isixs.paceon.api.badge.dto.NewBadgesData;
import com.isixs.paceon.api.badge.dto.NewBadgesResponseEnvelope;
import com.isixs.paceon.api.badge.service.RunBadgeService;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/runs/{run_id}/badges")
public class RunBadgeController {

    private final RunBadgeService runBadgeService;
    private final CurrentUserProvider currentUserProvider;

    public RunBadgeController(
            RunBadgeService runBadgeService,
            CurrentUserProvider currentUserProvider
    ) {
        this.runBadgeService = runBadgeService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping("/new")
    public ResponseEntity<NewBadgesResponseEnvelope> listNewBadges(
            @PathVariable("run_id") UUID runId
    ) {
        Integer userId = currentUserProvider.currentUserId();
        NewBadgesData data = runBadgeService.listNewBadges(userId, runId);
        return ResponseEntity.ok(new NewBadgesResponseEnvelope(data));
    }
}

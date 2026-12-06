package com.isixs.paceon.api.runnerstate.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.runnerstate.dto.RunnerStateData;
import com.isixs.paceon.api.runnerstate.dto.RunnerStateResponseEnvelope;
import com.isixs.paceon.api.runnerstate.service.RunnerStateService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/runner-state")
public class RunnerStateController {

    private final RunnerStateService runnerStateService;
    private final CurrentUserProvider currentUserProvider;

    public RunnerStateController(
            RunnerStateService runnerStateService,
            CurrentUserProvider currentUserProvider
    ) {
        this.runnerStateService = runnerStateService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ResponseEntity<RunnerStateResponseEnvelope> get() {
        Integer userId = currentUserProvider.currentUserId();
        RunnerStateData data = runnerStateService.get(userId);
        return ResponseEntity.ok(new RunnerStateResponseEnvelope(data));
    }
}

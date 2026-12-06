package com.isixs.paceon.api.testrun.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.testrun.dto.TestRunStatusData;
import com.isixs.paceon.api.testrun.dto.TestRunStatusResponseEnvelope;
import com.isixs.paceon.api.testrun.service.TestRunStatusService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/test-runs")
public class TestRunStatusController {

    private final TestRunStatusService testRunStatusService;
    private final CurrentUserProvider currentUserProvider;

    public TestRunStatusController(
            TestRunStatusService testRunStatusService,
            CurrentUserProvider currentUserProvider
    ) {
        this.testRunStatusService = testRunStatusService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping("/status")
    public ResponseEntity<TestRunStatusResponseEnvelope> get() {
        Integer userId = currentUserProvider.currentUserId();
        TestRunStatusData data = testRunStatusService.get(userId);
        return ResponseEntity.ok(new TestRunStatusResponseEnvelope(data));
    }
}

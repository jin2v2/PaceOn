package com.isixs.paceon.api.report.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.report.dto.RunListData;
import com.isixs.paceon.api.report.dto.RunListResponseEnvelope;
import com.isixs.paceon.api.report.dto.RunReportData;
import com.isixs.paceon.api.report.dto.RunReportResponseEnvelope;
import com.isixs.paceon.api.report.service.RunListService;
import com.isixs.paceon.api.report.service.RunReportService;
import com.isixs.paceon.domain.running.type.RunType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/runs")
public class RunReportController {

    private final RunReportService runReportService;
    private final RunListService runListService;
    private final CurrentUserProvider currentUserProvider;

    public RunReportController(
            RunReportService runReportService,
            RunListService runListService,
            CurrentUserProvider currentUserProvider
    ) {
        this.runReportService = runReportService;
        this.runListService = runListService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public ResponseEntity<RunListResponseEnvelope> list(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "run_type", required = false) RunType runType
    ) {
        Integer userId = currentUserProvider.currentUserId();
        RunListData data = runListService.list(userId, cursor, size, runType);
        return ResponseEntity.ok(new RunListResponseEnvelope(data));
    }

    @GetMapping("/{run_id}/report")
    public ResponseEntity<RunReportResponseEnvelope> get(
            @PathVariable("run_id") UUID runId
    ) {
        Integer userId = currentUserProvider.currentUserId();
        RunReportData data = runReportService.get(userId, runId);
        return ResponseEntity.ok(new RunReportResponseEnvelope(data));
    }
}

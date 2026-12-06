package com.isixs.paceon.api.report.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.report.dto.WeeklyReportData;
import com.isixs.paceon.api.report.dto.WeeklyReportResponseEnvelope;
import com.isixs.paceon.api.report.service.WeeklyReportService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports")
public class WeeklyReportController {

    private final WeeklyReportService weeklyReportService;
    private final CurrentUserProvider currentUserProvider;

    public WeeklyReportController(
            WeeklyReportService weeklyReportService,
            CurrentUserProvider currentUserProvider
    ) {
        this.weeklyReportService = weeklyReportService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping("/weekly")
    public ResponseEntity<WeeklyReportResponseEnvelope> get(
            @RequestParam(name = "weeks", defaultValue = "8") int weeks
    ) {
        Integer userId = currentUserProvider.currentUserId();
        WeeklyReportData data = weeklyReportService.get(userId, weeks);
        return ResponseEntity.ok(new WeeklyReportResponseEnvelope(data));
    }
}

package com.isixs.paceon.api.report.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.report.dto.RunListData;
import com.isixs.paceon.api.report.dto.RunListItem;
import com.isixs.paceon.api.report.dto.RunReportData;
import com.isixs.paceon.api.report.dto.RunReportError;
import com.isixs.paceon.api.report.dto.RunReportResult;
import com.isixs.paceon.api.report.service.RunListService;
import com.isixs.paceon.api.report.service.RunReportService;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.api.running.exception.RunExceptionHandler;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class RunReportControllerTest {

    @Mock
    private RunReportService runReportService;

    @Mock
    private RunListService runListService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new RunReportController(
                        runReportService,
                        runListService,
                        currentUserProvider
                ))
                .setControllerAdvice(new RunExceptionHandler())
                .build();
    }

    @Test
    void returnsRunListUsingSwaggerContract() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runListService.list(15, null, 20, null)).willReturn(new RunListData(
                List.of(new RunListItem(
                        runId,
                        RunType.DAILY,
                        ReportStatus.READY,
                        Instant.parse("2026-09-19T06:00:00Z"),
                        Instant.parse("2026-09-19T06:30:00Z"),
                        new BigDecimal("5125.40"),
                        1799,
                        351,
                        (short) 162,
                        Instant.parse("2026-09-19T05:59:50Z")
                )),
                "next-cursor"
        ));

        mockMvc.perform(get("/api/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.items[0].run_type").value("DAILY"))
                .andExpect(jsonPath("$.data.items[0].report_status").value("READY"))
                .andExpect(jsonPath("$.data.items[0].started_at").value("2026-09-19T06:00:00Z"))
                .andExpect(jsonPath("$.data.items[0].ended_at").value("2026-09-19T06:30:00Z"))
                .andExpect(jsonPath("$.data.items[0].distance_m").value(5125.40))
                .andExpect(jsonPath("$.data.items[0].duration_s").value(1799))
                .andExpect(jsonPath("$.data.items[0].avg_pace_sec_per_km").value(351))
                .andExpect(jsonPath("$.data.items[0].avg_hr_bpm").value(162))
                .andExpect(jsonPath("$.data.items[0].created_at").value("2026-09-19T05:59:50Z"))
                .andExpect(jsonPath("$.data.next_cursor").value("next-cursor"));
        verify(runListService).list(15, null, 20, null);
    }

    @Test
    void forwardsCursorSizeAndRunTypeFilters() throws Exception {
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runListService.list(15, "cursor-value", 5, RunType.TEST_6MIN))
                .willReturn(new RunListData(List.of(), null));

        mockMvc.perform(get("/api/runs")
                        .queryParam("cursor", "cursor-value")
                        .queryParam("size", "5")
                        .queryParam("run_type", "TEST_6MIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.next_cursor").value(nullValue()));
        verify(runListService).list(15, "cursor-value", 5, RunType.TEST_6MIN);
    }

    @Test
    void returnsBadRequestForUnknownRunType() throws Exception {
        mockMvc.perform(get("/api/runs").queryParam("run_type", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void returnsProcessingUsingSwaggerContract() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runReportService.get(15, runId)).willReturn(new RunReportData(
                runId,
                RunType.DAILY,
                ReportStatus.PROCESSING,
                null,
                null
        ));

        mockMvc.perform(get("/api/runs/{run_id}/report", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.run_type").value("DAILY"))
                .andExpect(jsonPath("$.data.report_status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.result").value(nullValue()))
                .andExpect(jsonPath("$.data.error").value(nullValue()));
        verify(runReportService).get(15, runId);
    }

    @Test
    void returnsReadyResultUsingSwaggerContract() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runReportService.get(15, runId)).willReturn(new RunReportData(
                runId,
                RunType.DAILY,
                ReportStatus.READY,
                new RunReportResult(
                        new BigDecimal("5125.40"),
                        1869,
                        1799,
                        351,
                        (short) 162,
                        Map.of(
                                "verdict", Map.of("label", "계획대로"),
                                "segments", List.of(Map.of("segment_no", 0))
                        ),
                        Instant.parse("2026-09-19T07:30:00Z")
                ),
                null
        ));

        mockMvc.perform(get("/api/runs/{run_id}/report", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.report_status").value("READY"))
                .andExpect(jsonPath("$.data.result.distance_m").value(5125.40))
                .andExpect(jsonPath("$.data.result.elapsed_s").value(1869))
                .andExpect(jsonPath("$.data.result.duration_s").value(1799))
                .andExpect(jsonPath("$.data.result.avg_pace_sec_per_km").value(351))
                .andExpect(jsonPath("$.data.result.avg_hr_bpm").value(162))
                .andExpect(jsonPath("$.data.result.report.verdict.label").value("계획대로"))
                .andExpect(jsonPath("$.data.result.report.segments[0].segment_no").value(0))
                .andExpect(jsonPath("$.data.result.processed_at").value("2026-09-19T07:30:00Z"))
                .andExpect(jsonPath("$.data.error").value(nullValue()));
    }

    @Test
    void returnsFailedWithErrorUsingSwaggerContract() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runReportService.get(15, runId)).willReturn(new RunReportData(
                runId,
                RunType.DAILY,
                ReportStatus.FAILED,
                null,
                RunReportError.analysisFailed()
        ));

        mockMvc.perform(get("/api/runs/{run_id}/report", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.report_status").value("FAILED"))
                .andExpect(jsonPath("$.data.result").value(nullValue()))
                .andExpect(jsonPath("$.data.error.code").value("RUN_REPORT_FAILED"))
                .andExpect(jsonPath("$.data.error.message").isNotEmpty());
    }

    @Test
    void returnsRunNotFoundForMissingOrOtherUsersRun() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runReportService.get(15, runId)).willThrow(RunApiException.runNotFound());

        mockMvc.perform(get("/api/runs/{run_id}/report", runId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RUN_NOT_FOUND"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
    }
}

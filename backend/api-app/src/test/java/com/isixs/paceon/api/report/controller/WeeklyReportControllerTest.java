package com.isixs.paceon.api.report.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.report.dto.WeeklyReportData;
import com.isixs.paceon.api.report.dto.WeeklyReportItem;
import com.isixs.paceon.api.report.service.WeeklyReportService;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.api.running.exception.RunExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class WeeklyReportControllerTest {

    @Mock
    private WeeklyReportService weeklyReportService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new WeeklyReportController(
                        weeklyReportService,
                        currentUserProvider
                ))
                .setControllerAdvice(new RunExceptionHandler())
                .build();
    }

    @Test
    void returnsWeeklyReportUsingSwaggerContractAndDefaultWeeks() throws Exception {
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(weeklyReportService.get(15, 8)).willReturn(new WeeklyReportData(
                "Asia/Seoul",
                List.of(new WeeklyReportItem(
                        LocalDate.parse("2026-09-14"),
                        LocalDate.parse("2026-09-20"),
                        2,
                        new BigDecimal("12500.00"),
                        4_500,
                        360
                ))
        ));

        mockMvc.perform(get("/api/reports/weekly"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.timezone").value("Asia/Seoul"))
                .andExpect(jsonPath("$.data.weeks[0].week_start").value("2026-09-14"))
                .andExpect(jsonPath("$.data.weeks[0].week_end").value("2026-09-20"))
                .andExpect(jsonPath("$.data.weeks[0].run_count").value(2))
                .andExpect(jsonPath("$.data.weeks[0].distance_m").value(12500.00))
                .andExpect(jsonPath("$.data.weeks[0].duration_s").value(4500))
                .andExpect(jsonPath("$.data.weeks[0].avg_pace_sec_per_km").value(360));
        verify(weeklyReportService).get(15, 8);
    }

    @Test
    void forwardsWeeksAndSerializesEmptyWeek() throws Exception {
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(weeklyReportService.get(15, 1)).willReturn(new WeeklyReportData(
                "Asia/Seoul",
                List.of(new WeeklyReportItem(
                        LocalDate.parse("2026-09-14"),
                        LocalDate.parse("2026-09-20"),
                        0,
                        BigDecimal.ZERO,
                        0,
                        null
                ))
        ));

        mockMvc.perform(get("/api/reports/weekly").queryParam("weeks", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.weeks[0].run_count").value(0))
                .andExpect(jsonPath("$.data.weeks[0].distance_m").value(0))
                .andExpect(jsonPath("$.data.weeks[0].duration_s").value(0))
                .andExpect(jsonPath("$.data.weeks[0].avg_pace_sec_per_km").value(nullValue()));
        verify(weeklyReportService).get(15, 1);
    }

    @Test
    void returnsBadRequestForMalformedOrOutOfRangeWeeks() throws Exception {
        mockMvc.perform(get("/api/reports/weekly").queryParam("weeks", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));

        given(currentUserProvider.currentUserId()).willReturn(15);
        given(weeklyReportService.get(15, 13))
                .willThrow(RunApiException.invalidRequest("weeks는 1 이상 12 이하여야 합니다."));
        mockMvc.perform(get("/api/reports/weekly").queryParam("weeks", "13"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.error.message").value("weeks는 1 이상 12 이하여야 합니다."));
    }
}

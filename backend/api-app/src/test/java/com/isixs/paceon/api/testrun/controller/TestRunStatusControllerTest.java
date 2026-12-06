package com.isixs.paceon.api.testrun.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.testrun.dto.TestRunStatusData;
import com.isixs.paceon.api.testrun.dto.TestStepStatusData;
import com.isixs.paceon.api.testrun.dto.TestStepsData;
import com.isixs.paceon.api.testrun.service.TestRunStatusService;
import com.isixs.paceon.api.testrun.type.TestInitializationStatus;
import com.isixs.paceon.api.testrun.type.TestStepStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TestRunStatusControllerTest {

    @Mock
    private TestRunStatusService testRunStatusService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new TestRunStatusController(
                        testRunStatusService,
                        currentUserProvider
                ))
                .build();
    }

    @Test
    void returnsTestProgressUsingSwaggerContract() throws Exception {
        UUID r1RunId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(testRunStatusService.get(15)).willReturn(new TestRunStatusData(
                TestInitializationStatus.IN_PROGRESS,
                new TestStepsData(
                        new TestStepStatusData(TestStepStatus.COMPLETED, r1RunId, ReportStatus.READY,
                                Instant.parse("2026-09-20T09:00:00Z")),
                        new TestStepStatusData(TestStepStatus.AVAILABLE, null),
                        new TestStepStatusData(TestStepStatus.LOCKED, null)
                ),
                RunType.TEST_6MIN,
                null
        ));

        mockMvc.perform(get("/api/test-runs/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.initialization_status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.data.tests.r1.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.tests.r1.run_id").value(r1RunId.toString()))
                .andExpect(jsonPath("$.data.tests.r1.report_status").value("READY"))
                .andExpect(jsonPath("$.data.tests.r1.ended_at").value("2026-09-20T09:00:00Z"))
                .andExpect(jsonPath("$.data.tests.r2.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.tests.r2.run_id").value(nullValue()))
                .andExpect(jsonPath("$.data.tests.r3.status").value("LOCKED"))
                .andExpect(jsonPath("$.data.next_run_type").value("TEST_6MIN"))
                .andExpect(jsonPath("$.data.retest_due_at").value(nullValue()));
        verify(testRunStatusService).get(15);
    }

    @Test
    void returnsReadyStateAndRetestDate() throws Exception {
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(testRunStatusService.get(15)).willReturn(new TestRunStatusData(
                TestInitializationStatus.READY,
                new TestStepsData(
                        new TestStepStatusData(TestStepStatus.COMPLETED, UUID.randomUUID()),
                        new TestStepStatusData(TestStepStatus.COMPLETED, UUID.randomUUID()),
                        new TestStepStatusData(TestStepStatus.COMPLETED, UUID.randomUUID())
                ),
                RunType.RETEST_12MIN,
                LocalDate.parse("2026-09-21")
        ));

        mockMvc.perform(get("/api/test-runs/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.initialization_status").value("READY"))
                .andExpect(jsonPath("$.data.next_run_type").value("RETEST_12MIN"))
                .andExpect(jsonPath("$.data.retest_due_at").value("2026-09-21"));
    }
}

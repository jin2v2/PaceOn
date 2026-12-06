package com.isixs.paceon.api.runnerstate.controller;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.runnerstate.dto.RunnerStateData;
import com.isixs.paceon.api.runnerstate.dto.RunnerStateStatus;
import com.isixs.paceon.api.runnerstate.service.RunnerStateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class RunnerStateControllerTest {

    @Mock
    private RunnerStateService runnerStateService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new RunnerStateController(
                        runnerStateService,
                        currentUserProvider
                ))
                .build();
    }

    @Test
    void returnsNotReadyUsingSwaggerContract() throws Exception {
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runnerStateService.get(15)).willReturn(RunnerStateData.notReady());

        mockMvc.perform(get("/api/runner-state"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NOT_READY"))
                .andExpect(jsonPath("$.data.state").value(nullValue()))
                .andExpect(jsonPath("$.data.next_action").value(nullValue()))
                .andExpect(jsonPath("$.data.updated_at").value(nullValue()));
        verify(runnerStateService).get(15);
    }

    @Test
    void returnsReadyStateUsingSwaggerContract() throws Exception {
        Instant updatedAt = Instant.parse("2026-09-19T05:30:00Z");
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runnerStateService.get(15)).willReturn(new RunnerStateData(
                RunnerStateStatus.READY,
                Map.of(
                        "tier", "beginner",
                        "confidence", "medium",
                        "zones", List.of(Map.of(
                                "zone", "Z1",
                                "label", "회복",
                                "pace_sec_per_km", 420
                        ))
                ),
                null,
                updatedAt
        ));

        mockMvc.perform(get("/api/runner-state"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY"))
                .andExpect(jsonPath("$.data.state.tier").value("beginner"))
                .andExpect(jsonPath("$.data.state.confidence").value("medium"))
                .andExpect(jsonPath("$.data.state.zones[0].zone").value("Z1"))
                .andExpect(jsonPath("$.data.state.zones[0].pace_sec_per_km").value(420))
                .andExpect(jsonPath("$.data.next_action").value(nullValue()))
                .andExpect(jsonPath("$.data.updated_at").value("2026-09-19T05:30:00Z"));
        verify(runnerStateService).get(15);
    }
}

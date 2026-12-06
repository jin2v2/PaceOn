package com.isixs.paceon.api.badge.controller;

import com.isixs.paceon.api.badge.dto.NewBadgeItem;
import com.isixs.paceon.api.badge.dto.NewBadgesData;
import com.isixs.paceon.api.badge.service.RunBadgeService;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.api.running.exception.RunExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class RunBadgeControllerTest {

    @Mock
    private RunBadgeService runBadgeService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new RunBadgeController(runBadgeService, currentUserProvider))
                .setControllerAdvice(new RunExceptionHandler())
                .build();
    }

    @Test
    void returnsBadgesFirstEarnedByRunUsingSwaggerContract() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runBadgeService.listNewBadges(15, runId)).willReturn(new NewBadgesData(
                runId,
                List.of(new NewBadgeItem(
                        "FIRST_RUN",
                        "첫걸음",
                        "RUN",
                        Instant.parse("2026-09-18T01:02:03Z")
                ))
        ));

        mockMvc.perform(get("/api/runs/{run_id}/badges/new", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.badges[0].badge_code").value("FIRST_RUN"))
                .andExpect(jsonPath("$.data.badges[0].name").value("첫걸음"))
                .andExpect(jsonPath("$.data.badges[0].category").value("RUN"))
                .andExpect(jsonPath("$.data.badges[0].earned_at")
                        .value("2026-09-18T01:02:03Z"));
        verify(runBadgeService).listNewBadges(15, runId);
    }

    @Test
    void returnsEmptyBadgesWhenRunEarnedNone() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runBadgeService.listNewBadges(15, runId))
                .willReturn(new NewBadgesData(runId, List.of()));

        mockMvc.perform(get("/api/runs/{run_id}/badges/new", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run_id").value(runId.toString()))
                .andExpect(jsonPath("$.data.badges").isArray())
                .andExpect(jsonPath("$.data.badges").isEmpty());
    }

    @Test
    void returnsRunNotFoundErrorForMissingOrOtherUsersRun() throws Exception {
        UUID runId = UUID.randomUUID();
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(runBadgeService.listNewBadges(15, runId))
                .willThrow(RunApiException.runNotFound());

        mockMvc.perform(get("/api/runs/{run_id}/badges/new", runId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RUN_NOT_FOUND"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
    }
}

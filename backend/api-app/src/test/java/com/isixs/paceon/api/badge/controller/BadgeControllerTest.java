package com.isixs.paceon.api.badge.controller;

import com.isixs.paceon.api.badge.dto.BadgeListData;
import com.isixs.paceon.api.badge.dto.BadgeProgress;
import com.isixs.paceon.api.badge.service.BadgeService;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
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

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class BadgeControllerTest {

    @Mock
    private BadgeService badgeService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new BadgeController(badgeService, currentUserProvider))
                .build();
    }

    @Test
    void returnsBadgeProgressForCurrentUserUsingSwaggerContract() throws Exception {
        Instant earnedAt = Instant.parse("2026-09-18T01:02:03Z");
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(badgeService.list(15)).willReturn(new BadgeListData(List.of(new BadgeProgress(
                "FIRST_RUN",
                "DISTANCE",
                "첫걸음",
                "첫 유효 러닝을 완료했어요.",
                "RUN_COUNT",
                Map.of("target_value", 1, "unit", "COUNT"),
                1L,
                true,
                earnedAt
        ))));

        mockMvc.perform(get("/api/badges"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].badge_code").value("FIRST_RUN"))
                .andExpect(jsonPath("$.data.items[0].category").value("DISTANCE"))
                .andExpect(jsonPath("$.data.items[0].name").value("첫걸음"))
                .andExpect(jsonPath("$.data.items[0].criteria_type").value("RUN_COUNT"))
                .andExpect(jsonPath("$.data.items[0].criteria_params.target_value").value(1))
                .andExpect(jsonPath("$.data.items[0].current_value").value(1))
                .andExpect(jsonPath("$.data.items[0].earned").value(true))
                .andExpect(jsonPath("$.data.items[0].earned_at")
                        .value("2026-09-18T01:02:03Z"));
        verify(badgeService).list(15);
    }

    @Test
    void returnsEmptyItemsWhenCatalogIsEmpty() throws Exception {
        given(currentUserProvider.currentUserId()).willReturn(15);
        given(badgeService.list(15)).willReturn(new BadgeListData(List.of()));

        mockMvc.perform(get("/api/badges"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }
}

package com.isixs.paceon.api.ranking.controller;

import com.isixs.paceon.api.auth.token.JwtTokenProvider;
import com.isixs.paceon.domain.ranking.entity.Ranking;
import com.isixs.paceon.domain.ranking.repository.RankingRepository;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class RankingControllerTest {
    private static final String PATH = "/api/rankings/weekly/current";
    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider tokens;
    @Autowired UserRepository users;
    @Autowired RankingRepository rankings;
    private User viewer;

    @BeforeEach
    void setUp() {
        viewer = User.createGoogleUser(UUID.randomUUID().toString(), Instant.now());
        viewer.changeNickname("Runner");
        viewer = users.saveAndFlush(viewer);
    }

    @Test
    void defaultQueryReturnsContractAndStoredWeekEvenIfClockHasAdvanced() throws Exception {
        seed();
        mvc.perform(get(PATH).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", aMapWithSize(8)))
                .andExpect(jsonPath("$.data.week_start").value("2026-09-13T15:00:00Z"))
                .andExpect(jsonPath("$.data.week_end").value("2026-09-20T15:00:00Z"))
                .andExpect(jsonPath("$.data.metric").value("DISTANCE"))
                .andExpect(jsonPath("$.data.selected_tier").value(2))
                .andExpect(jsonPath("$.data.my_tier").value(2))
                .andExpect(jsonPath("$.data.top", hasSize(1)))
                .andExpect(jsonPath("$.data.me", aMapWithSize(6)))
                .andExpect(jsonPath("$.data.me.rank").value(1))
                .andExpect(jsonPath("$.data.me.nickname").value("Runner"))
                .andExpect(jsonPath("$.data.me.tier").value(2))
                .andExpect(jsonPath("$.data.me.distance_m").value(700))
                .andExpect(jsonPath("$.data.me.best_1km_pace_s").value(nullValue()))
                .andExpect(jsonPath("$.data.me.is_me").value(true))
                .andExpect(jsonPath("$.data.neighbors", hasSize(1)));
    }

    @Test
    void paceWithoutRecordAndDifferentTierReturnNullMe() throws Exception {
        seed();
        mvc.perform(get(PATH).param("metric", "PACE").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.me").value(nullValue()))
                .andExpect(jsonPath("$.data.top").isEmpty())
                .andExpect(jsonPath("$.data.neighbors").isEmpty());
        mvc.perform(get(PATH).param("tier", "3").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.my_tier").value(2))
                .andExpect(jsonPath("$.data.selected_tier").value(3))
                .andExpect(jsonPath("$.data.me").value(nullValue()))
                .andExpect(jsonPath("$.data.neighbors").isEmpty());
    }

    @Test
    void missingRankingReturnsServiceUnavailableInCommonErrorEnvelope() throws Exception {
        mvc.perform(get(PATH).header("Authorization", bearer()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("RANKING_NOT_READY"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "6", "-1", "abc", "1.5"})
    void invalidTierReturnsInvalidRequest(String tier) throws Exception {
        mvc.perform(get(PATH).param("tier", tier).header("Authorization", bearer()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void invalidMetricReturnsInvalidRequest() throws Exception {
        mvc.perform(get(PATH).param("metric", "distance").header("Authorization", bearer()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void requiresValidBearerAndActiveExistingUser() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(get(PATH).header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
        viewer.deactivate();
        users.saveAndFlush(viewer);
        mvc.perform(get(PATH).header("Authorization", bearer()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("USER_INACTIVE"));
        mvc.perform(get(PATH).header("Authorization", "Bearer " + tokens.issue(Integer.MAX_VALUE).value()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    private void seed() {
        rankings.saveAndFlush(Ranking.create(viewer.getId(), LocalDate.of(2026, 9, 14), (short) 2, 700, null,
                Instant.parse("2026-09-18T00:00:00Z")));
    }

    private String bearer() { return "Bearer " + tokens.issue(viewer.getId()).value(); }
}

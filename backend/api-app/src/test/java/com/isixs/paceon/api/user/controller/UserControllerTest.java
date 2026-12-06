package com.isixs.paceon.api.user.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.isixs.paceon.api.user.dto.UserProfileResponse;
import com.isixs.paceon.api.user.dto.HeartRateConsentResponse;
import com.isixs.paceon.api.user.dto.NicknameAvailabilityResponse;
import com.isixs.paceon.api.user.dto.NicknameUpdateResponse;
import com.isixs.paceon.api.user.service.UserProfileService;
import com.isixs.paceon.api.user.service.WithdrawUserService;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {
    @Mock WithdrawUserService withdraw;
    @Mock UserProfileService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() { mvc = MockMvcBuilders.standaloneSetup(new UserController(withdraw, profiles)).build(); }

    @Test
    void withdrawReturnsNoContentWithoutBody() throws Exception {
        mvc.perform(delete("/api/users/me"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        verify(withdraw).withdraw();
    }

    @Test
    void completeProfileReturnsDataWrapper() throws Exception {
        when(profiles.completeProfile(any())).thenReturn(new UserProfileResponse(
                "Runner", (short) 2000, new BigDecimal("165.5"), new BigDecimal("55.3"),
                true, false, Instant.parse("2026-09-18T00:00:00Z"),
                Instant.parse("2026-09-17T00:00:00Z"), Instant.parse("2026-09-18T00:00:00Z")));

        mvc.perform(put("/api/users/me/profile")
                        .contentType("application/json")
                        .content("""
                                {"nickname":"Runner","birth_year":2000,"height_cm":165.5,
                                 "weight_kg":55.3,"heart_rate_consent":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Runner"))
                .andExpect(jsonPath("$.data.profile_completed").value(true))
                .andExpect(jsonPath("$.data.heart_rate_consent").value(false));
        verify(profiles).completeProfile(any());
    }

    @Test
    void getMyProfileReturnsDataWrapper() throws Exception {
        when(profiles.getMyProfile()).thenReturn(new UserProfileResponse(
                "Runner", (short) 2000, new BigDecimal("165.5"), new BigDecimal("55.3"),
                true, true, Instant.parse("2026-09-18T00:00:00Z"),
                Instant.parse("2026-09-17T00:00:00Z"), Instant.parse("2026-09-18T00:00:00Z")));

        mvc.perform(get("/api/users/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Runner"))
                .andExpect(jsonPath("$.data.profile_completed").value(true))
                .andExpect(jsonPath("$.data.heart_rate_consent").value(true));
        verify(profiles).getMyProfile();
    }

    @Test
    void nicknameAvailabilityReturnsDataWrapper() throws Exception {
        when(profiles.checkNicknameAvailability("Runner"))
                .thenReturn(new NicknameAvailabilityResponse(true));

        mvc.perform(get("/api/users/nickname/availability").param("nickname", "Runner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(true));
        verify(profiles).checkNicknameAvailability("Runner");
    }

    @Test
    void changeNicknameReturnsMinimalDataWrapper() throws Exception {
        when(profiles.changeNickname(any())).thenReturn(new NicknameUpdateResponse(
                "NewRun", Instant.parse("2026-09-18T00:00:00Z")));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                        "/api/users/me/nickname")
                        .contentType("application/json")
                        .content("{\"nickname\":\"NewRun\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("NewRun"))
                .andExpect(jsonPath("$.data.updated_at").value("2026-09-18T00:00:00Z"))
                .andExpect(jsonPath("$.data.profile_completed").doesNotExist());
        verify(profiles).changeNickname(any());
    }

    @Test
    void invalidChangeNicknameRequestIsRejectedBeforeService() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                        "/api/users/me/nickname")
                        .contentType("application/json")
                        .content("{\"nickname\":\"Runner999\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(profiles);
    }

    @Test
    void updateBodyProfileReturnsExistingProfileResponseWrapper() throws Exception {
        when(profiles.updateBodyProfile(any())).thenReturn(new UserProfileResponse(
                "Runner", (short) 2000, new BigDecimal("168.5"), new BigDecimal("55.0"),
                true, true, Instant.parse("2026-09-18T00:00:00Z"),
                Instant.parse("2026-09-17T00:00:00Z"), Instant.parse("2026-09-18T00:00:00Z")));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                        "/api/users/me/body-profile")
                        .contentType("application/json")
                        .content("{\"height_cm\":168.5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Runner"))
                .andExpect(jsonPath("$.data.height_cm").value(168.5))
                .andExpect(jsonPath("$.data.weight_kg").value(55.0))
                .andExpect(jsonPath("$.data.profile_completed").value(true));
        verify(profiles).updateBodyProfile(any());
    }

    @Test
    void updateHeartRateConsentReturnsMinimalDataWrapper() throws Exception {
        when(profiles.updateHeartRateConsent(any())).thenReturn(new HeartRateConsentResponse(
                true, Instant.parse("2026-09-18T00:00:00Z")));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                        "/api/users/me/consents/heart-rate")
                        .contentType("application/json")
                        .content("{\"granted\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.granted").value(true))
                .andExpect(jsonPath("$.data.updated_at").exists())
                .andExpect(jsonPath("$.data.profile_completed").doesNotExist());
        verify(profiles).updateHeartRateConsent(any());
    }


    @Test
    void invalidProfileRequestIsRejectedBeforeService() throws Exception {
        mvc.perform(put("/api/users/me/profile")
                        .contentType("application/json")
                        .content("""
                                {"nickname":"Runner999","birth_year":2000,"height_cm":165.5,
                                 "weight_kg":55.3,"heart_rate_consent":false}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(profiles);
    }
}

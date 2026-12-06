package com.isixs.paceon.api;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.isixs.paceon.api.auth.token.JwtTokenProvider;
import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.exception.*;
import com.isixs.paceon.api.common.response.ApiResponse;
import com.isixs.paceon.api.common.security.SecurityErrorHandler;
import com.isixs.paceon.api.testrun.repository.TestAnalysisRepository;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import java.time.Instant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;

@SpringBootTest(properties = {
        "paceon.auth.google.client-id=test-client"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(SecurityWebTest.ProbeController.class)
class SecurityWebTest {
    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider tokens;
    @Autowired SecurityErrorHandler errors;
    @Autowired UserRepository users;
    @MockBean RefreshTokenStore refreshStore;
    @MockitoBean TestAnalysisRepository testAnalysisRepository;
    private Integer securityUserId;

    @BeforeEach
    void ensureActiveUser() {
        User user = users.saveAndFlush(User.createGoogleUser("security-" + java.util.UUID.randomUUID(), Instant.now()));
        securityUserId = user.getId();
    }

    @Test void healthIsPublicWithoutRedis() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test void testRunStatusRequiresBearerAuthentication() throws Exception {
        mvc.perform(get("/api/test-runs/status"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test void prescriptionCreationRequiresBearerAuthentication() throws Exception {
        mvc.perform(post("/api/prescriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requested_zone\":\"Z2\",\"available_min\":40}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test void prescriptionQueryRequiresBearerAuthentication() throws Exception {
        mvc.perform(get("/api/prescriptions/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test void googleEndpointAcceptsAnonymousRequestWithoutBearerAuthentication() throws Exception {
        var result = mvc.perform(post("/api/auth/google")
                        .header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id_token\":\"invalid\",\"device_id\":\"device\",\"platform\":\"ANDROID\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_GOOGLE_ID_TOKEN"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty()).andReturn();
        assertThat(result.getRequest().getSession(false)).isNull();
        assertThat(result.getResponse().getHeader("Set-Cookie")).isNull();
        mvc.perform(get("/api/test/value")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/test/value").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
    }

    @Test void refreshEndpointIgnoresInvalidBearerAndValidatesRefreshBody() throws Exception {
        mvc.perform(post("/api/auth/refresh")
                        .header("Authorization", "Bearer expired-or-invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refresh_token\":\"invalid\",\"device_id\":\"device\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
    }

    @Test void logoutPathIsNotHandledByDefaultLogoutFilter() throws Exception {
        mvc.perform(get("/logout")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(post("/logout")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test void logoutEndpointRequiresValidAccessBearer() throws Exception {
        mvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refresh_token\":\"invalid\",\"device_id\":\"device\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(post("/api/auth/logout")
                        .header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refresh_token\":\"invalid\",\"device_id\":\"device\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
        mvc.perform(post("/api/auth/logout")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refresh_token\":\"malformed\",\"device_id\":\"device\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test void runnerStateRequiresAuthenticationAndReturnsNotReadyForNewUser() throws Exception {
        mvc.perform(get("/api/runner-state"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/runner-state").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NOT_READY"))
                .andExpect(jsonPath("$.data.state").value(nullValue()))
                .andExpect(jsonPath("$.data.next_action").value(nullValue()))
                .andExpect(jsonPath("$.data.updated_at").value(nullValue()));
    }

    @Test void runReportRequiresAuthentication() throws Exception {
        String runId = java.util.UUID.randomUUID().toString();

        mvc.perform(get("/api/runs/{run_id}/report", runId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/runs/{run_id}/report", runId)
                        .header("Authorization", bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RUN_NOT_FOUND"));
    }

    @Test void runListRequiresAuthenticationAndReturnsEmptyListForNewUser() throws Exception {
        mvc.perform(get("/api/runs"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/runs").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.next_cursor").value(nullValue()));
    }

    @Test void weeklyReportRequiresAuthenticationAndReturnsEmptyWeeksForNewUser() throws Exception {
        mvc.perform(get("/api/reports/weekly"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/reports/weekly").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.timezone").value("Asia/Seoul"))
                .andExpect(jsonPath("$.data.weeks.length()").value(8))
                .andExpect(jsonPath("$.data.weeks[0].run_count").value(0))
                .andExpect(jsonPath("$.data.weeks[0].distance_m").value(0))
                .andExpect(jsonPath("$.data.weeks[0].duration_s").value(0))
                .andExpect(jsonPath("$.data.weeks[0].avg_pace_sec_per_km").value(nullValue()));
    }

    @Test void inactiveUserIsBlockedExceptForWithdrawalRetry() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.deactivate();
        users.saveAndFlush(user);

        mvc.perform(get("/api/test/value").header("Authorization", bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("USER_INACTIVE"));
        mvc.perform(get("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("USER_INACTIVE"));
        mvc.perform(delete("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        org.mockito.Mockito.verify(refreshStore).revokeAllForUser(securityUserId);
    }

    @Test void activeUserWithdrawalDeactivatesAccountAndReturnsNoContent() throws Exception {
        mvc.perform(delete("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(users.findById(securityUserId).orElseThrow().isActive()).isFalse();
        org.mockito.Mockito.verify(refreshStore).revokeAllForUser(securityUserId);
    }

    @Test void activeUserCanCompleteProfile() throws Exception {
        mvc.perform(put("/api/users/me/profile").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nickname":"Runner1","birth_year":2000,"height_cm":165.5,
                                 "weight_kg":55.3,"heart_rate_consent":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Runner1"))
                .andExpect(jsonPath("$.data.profile_completed").value(true))
                .andExpect(jsonPath("$.data.heart_rate_consent").value(false));

        User saved = users.findById(securityUserId).orElseThrow();
        assertThat(saved.isProfileCompleted()).isTrue();
        assertThat(saved.isConsentGranted()).isFalse();

        mvc.perform(get("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Runner1"))
                .andExpect(jsonPath("$.data.birth_year").value(2000))
                .andExpect(jsonPath("$.data.height_cm").value(165.5))
                .andExpect(jsonPath("$.data.weight_kg").value(55.3))
                .andExpect(jsonPath("$.data.profile_completed").value(true))
                .andExpect(jsonPath("$.data.heart_rate_consent").value(false));
    }

    @Test
    void completedUserCanChangeHeartRateConsentAndReturnsConsentTimestamp() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Heart", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), false, Instant.now());
        users.saveAndFlush(user);
        Instant beforeConsent = users.findById(securityUserId).orElseThrow().getConsentUpdatedAt();
        Instant beforeUpdated = users.findById(securityUserId).orElseThrow().getUpdatedAt();

        var result = mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granted\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.granted").value(true))
                .andExpect(jsonPath("$.data.profile_completed").doesNotExist())
                .andReturn();

        User saved = users.findById(securityUserId).orElseThrow();
        assertThat(saved.isConsentGranted()).isTrue();
        assertThat(saved.getConsentUpdatedAt()).isAfter(beforeConsent);
        assertThat(saved.getUpdatedAt()).isAfter(beforeUpdated);
        String responseTimestamp = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(result.getResponse().getContentAsString()).path("data").path("updated_at").asText();
        assertThat(java.time.Duration.between(Instant.parse(responseTimestamp), saved.getConsentUpdatedAt()).abs())
                .isLessThanOrEqualTo(java.time.Duration.ofNanos(2_000));
    }

    @Test
    void unchangedHeartRateConsentIsIdempotent() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Heart", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), true, Instant.now());
        users.saveAndFlush(user);
        User before = users.findById(securityUserId).orElseThrow();

        var result = mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granted\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.granted").value(true))
                .andReturn();

        User after = users.findById(securityUserId).orElseThrow();
        assertThat(after.getConsentUpdatedAt()).isEqualTo(before.getConsentUpdatedAt());
        assertThat(after.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(result.getResponse().getContentAsString()).contains(before.getConsentUpdatedAt().toString());
    }

    @Test
    void heartRateConsentRejectsInvalidGrantValues() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Heart", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), false, Instant.now());
        users.saveAndFlush(user);

        String[] bodies = {
                "{}", "{\"granted\":null}", "{\"granted\":\"true\"}",
                "{\"granted\":1}", "{\"granted\":[]}", "{\"granted\":{}}"
        };
        for (String body : bodies) {
            mvc.perform(patch("/api/users/me/consents/heart-rate")
                            .header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        }
        mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void heartRateConsentRespectsUserStateAndAuthentication() throws Exception {
        mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granted\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PROFILE_INCOMPLETE"));
        mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granted\":true}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granted\":true}"))
                .andExpect(status().isUnauthorized());

        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Heart", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), false, Instant.now());
        user.deactivate();
        users.saveAndFlush(user);
        mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granted\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("USER_INACTIVE"));
        mvc.perform(patch("/api/users/me/consents/heart-rate")
                        .header("Authorization", "Bearer " + tokens.issue(999999).value())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granted\":true}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void completedUserCanChangeNicknameAndResponseIsMinimal() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Runner", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), true, Instant.now());
        users.saveAndFlush(user);
        Instant unchanged = users.findById(securityUserId).orElseThrow().getUpdatedAt();

        mvc.perform(patch("/api/users/me/nickname")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"Runner\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Runner"))
                .andExpect(jsonPath("$.data.updated_at").value(unchanged.toString()))
                .andExpect(jsonPath("$.data.profile_completed").doesNotExist());

        mvc.perform(patch("/api/users/me/nickname")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"runner\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("runner"));

        assertThat(users.findById(securityUserId).orElseThrow().getNickname()).isEqualTo("runner");
        assertThat(users.findById(securityUserId).orElseThrow().getUpdatedAt()).isAfter(unchanged);
    }

    @Test
    void incompleteUserCannotChangeNickname() throws Exception {
        mvc.perform(patch("/api/users/me/nickname")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"Runner\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PROFILE_INCOMPLETE"));
    }

    @Test
    void nicknameChangeRequiresAccessBearer() throws Exception {
        mvc.perform(patch("/api/users/me/nickname")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"Runner\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(patch("/api/users/me/nickname")
                        .header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"Runner\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
    }

    @Test
    void completedUserCanPartiallyUpdateBodyProfile() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Body", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), true, Instant.now());
        users.saveAndFlush(user);
        Instant before = users.findById(securityUserId).orElseThrow().getUpdatedAt();

        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168.5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Body"))
                .andExpect(jsonPath("$.data.birth_year").value(2000))
                .andExpect(jsonPath("$.data.height_cm").value(168.5))
                .andExpect(jsonPath("$.data.weight_kg").value(60.0))
                .andExpect(jsonPath("$.data.profile_completed").value(true));

        User saved = users.findById(securityUserId).orElseThrow();
        assertThat(saved.getBirthYear()).isEqualTo((short) 2000);
        assertThat(saved.getHeightCm()).isEqualByComparingTo("168.5");
        assertThat(saved.getWeightKg()).isEqualByComparingTo("60.0");
        assertThat(saved.getUpdatedAt()).isAfter(before);
    }

    @Test
    void unchangedBodyProfileDoesNotUpdateUpdatedAt() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Body", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), true, Instant.now());
        users.saveAndFlush(user);
        Instant before = users.findById(securityUserId).orElseThrow().getUpdatedAt();

        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":165.0,\"weight_kg\":60.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updated_at").value(before.toString()));
        assertThat(users.findById(securityUserId).orElseThrow().getUpdatedAt()).isEqualTo(before);
    }

    @Test
    void bodyProfileRejectsEmptyNullWrongTypeAndExcessPrecision() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Body", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), true, Instant.now());
        users.saveAndFlush(user);

        String[] bodies = {
                "{}",
                "{\"height_cm\":null}",
                "{\"birth_year\":\"2000\"}",
                "{\"birth_year\":2000.5}",
                "{\"height_cm\":\"168.5\"}",
                "{\"weight_kg\":55.12}"
        };
        for (String body : bodies) {
            mvc.perform(patch("/api/users/me/body-profile")
                            .header("Authorization", bearer())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        }

        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void bodyProfileRejectsUnknownProperties() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Unknown1", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), true, Instant.now());
        users.saveAndFlush(user);

        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"weight\":55.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"birth_year\":2000,\"weight\":55.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"birth_year\":2000,\"weight_kg\":55.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.birth_year").value(2000))
                .andExpect(jsonPath("$.data.weight_kg").value(55.0));
    }

    @Test
    void bodyProfileSerializesNormalizedDecimalValuesWithoutScientificNotation() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.completeProfile("Decimal1", (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("60.0"), true, Instant.now());
        users.saveAndFlush(user);

        var result = mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168.50,\"weight_kg\":300.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.height_cm").value(168.5))
                .andExpect(jsonPath("$.data.weight_kg").value(300.0))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("3E+2");
        User saved = users.findById(securityUserId).orElseThrow();
        assertThat(saved.getHeightCm().scale()).isEqualTo(1);
        assertThat(saved.getWeightKg().scale()).isEqualTo(1);

        var second = mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168,\"weight_kg\":60.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.height_cm").value(168.0))
                .andExpect(jsonPath("$.data.weight_kg").value(60.0))
                .andReturn();
        assertThat(second.getResponse().getContentAsString()).doesNotContain("6E+1");
    }

    @Test
    void bodyProfileRequiresAccessBearer() throws Exception {
        mvc.perform(patch("/api/users/me/body-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168.5}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168.5}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
    }

    @Test
    void inactiveUserCannotUpdateBodyProfile() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.deactivate();
        users.saveAndFlush(user);

        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168.5}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("USER_INACTIVE"));
    }

    @Test
    void incompleteUserCannotUpdateBodyProfile() throws Exception {
        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168.5}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PROFILE_INCOMPLETE"));
    }

    @Test
    void bodyProfileWithUnknownUserIdReturnsUnauthorized() throws Exception {
        mvc.perform(patch("/api/users/me/body-profile")
                        .header("Authorization", "Bearer " + tokens.issue(999999).value())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"height_cm\":168.5}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test void incompleteUserCanReadProfileWithUnsetFields() throws Exception {
        mvc.perform(get("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.birth_year").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.height_cm").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.weight_kg").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.profile_completed").value(false))
                .andExpect(jsonPath("$.data.heart_rate_consent").value(false))
                .andExpect(jsonPath("$.data.consent_updated_at").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void nicknameAvailabilityAllowsIncompleteUserAndReportsOtherUsers() throws Exception {
        String nickname = "A" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 7);
        mvc.perform(get("/api/users/nickname/availability")
                        .param("nickname", nickname)
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(true));

        User other = users.saveAndFlush(User.createGoogleUser("availability-other-" + java.util.UUID.randomUUID(), Instant.now()));
        other.completeProfile(nickname, (short) 2000, new java.math.BigDecimal("165.0"),
                new java.math.BigDecimal("55.0"), true, Instant.now());
        users.saveAndFlush(other);

        mvc.perform(get("/api/users/nickname/availability")
                        .param("nickname", nickname.toLowerCase())
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false));
    }

    @Test
    void nicknameAvailabilityRejectsInvalidInput() throws Exception {
        mvc.perform(get("/api/users/nickname/availability")
                        .param("nickname", "Runner 1")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mvc.perform(get("/api/users/nickname/availability")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void nicknameAvailabilityRequiresValidAccessBearer() throws Exception {
        mvc.perform(get("/api/users/nickname/availability").param("nickname", "Runner"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(get("/api/users/nickname/availability")
                        .param("nickname", "Runner")
                        .header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
    }

    @Test
    void inactiveUserCannotCheckNicknameAvailability() throws Exception {
        User user = users.findById(securityUserId).orElseThrow();
        user.deactivate();
        users.saveAndFlush(user);

        mvc.perform(get("/api/users/nickname/availability")
                        .param("nickname", "Runner")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("USER_INACTIVE"));
    }

    @Test void profileReadRequiresAccessBearer() throws Exception {
        mvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
    }

    @Test void profileReadWithUnknownUserIdReturnsUnauthorized() throws Exception {
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + tokens.issue(999999).value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test void withdrawalReturnsNoContentWhenStorageCleanupFailsAndCanBeRetried() throws Exception {
        org.mockito.Mockito.doThrow(new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE))
                .when(refreshStore).revokeAllForUser(securityUserId);

        mvc.perform(delete("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        assertThat(users.findById(securityUserId).orElseThrow().isActive()).isFalse();

        mvc.perform(delete("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        org.mockito.Mockito.verify(refreshStore, org.mockito.Mockito.times(2))
                .revokeAllForUser(securityUserId);

        org.mockito.Mockito.reset(refreshStore);
        mvc.perform(delete("/api/users/me").header("Authorization", bearer()))
                .andExpect(status().isNoContent());
        org.mockito.Mockito.verify(refreshStore).revokeAllForUser(securityUserId);
    }

    @Test void withdrawalRequiresAccessBearer() throws Exception {
        mvc.perform(delete("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(delete("/api/users/me").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_ACCESS_TOKEN"));
    }

    @Test void validAccessTokenAndDataWrapper() throws Exception {
        mvc.perform(get("/api/test/value").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("ok"))
                .andExpect(jsonPath("$.status").doesNotExist());
    }

    @Test void mvcErrorsAreConsistentAndNeverEchoRejectedSecrets() throws Exception {
        mvc.perform(post("/api/test/value").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty()).andExpect(jsonPath("$.error.details").doesNotExist());
        mvc.perform(post("/api/test/value").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("secret-not-json"))
                .andExpect(status().isBadRequest()).andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("secret-not-json"))));
        mvc.perform(get("/api/test/failure").header("Authorization", bearer()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error.code").value("AUTH_STORAGE_UNAVAILABLE"));
        mvc.perform(get("/api/test/denied").header("Authorization", bearer()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        mvc.perform(get("/missing").header("Authorization", bearer()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(delete("/api/test/value").header("Authorization", bearer()))
                .andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
        assertThat(org.slf4j.MDC.get("trace_id")).isNull();
    }

    @Test void security403UsesSameEnvelope() throws Exception {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        errors.handle(request, response, new AccessDeniedException("private error"));
        assertThat(response.getStatus()).isEqualTo(403);
        var body = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response.getContentAsString());
        assertThat(body.path("error").path("code").asText()).isEqualTo("ACCESS_DENIED");
        assertThat(body.path("trace_id").asText()).isNotBlank();
        assertThat(response.getContentAsString()).doesNotContain("private error");
    }

    private String bearer() { return "Bearer " + tokens.issue(securityUserId).value(); }

    @RestController
    static class ProbeController {
        @GetMapping("/api/test/value") ApiResponse<String> getValue() { return new ApiResponse<>("ok"); }
        @PostMapping("/api/test/value") ApiResponse<String> postValue(@Valid @RequestBody Input input) {
            return new ApiResponse<>(input.value());
        }
        @GetMapping("/api/test/failure") void fail() { throw new ApiException(ErrorCode.AUTH_STORAGE_UNAVAILABLE); }
        @GetMapping("/api/test/denied") void denied() { throw new AccessDeniedException("private"); }
    }
    record Input(@NotBlank String value) {}
}

package com.isixs.paceon.api.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.api.user.dto.CompleteProfileRequest;
import com.isixs.paceon.api.user.dto.ChangeNicknameRequest;
import com.isixs.paceon.api.user.dto.HeartRateConsentRequest;
import com.isixs.paceon.api.user.dto.NicknameAvailabilityResponse;
import com.isixs.paceon.api.user.dto.UpdateBodyProfileRequest;
import com.isixs.paceon.api.user.dto.UserProfileResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

class UserProfileServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-18T00:00:00Z");
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final UserRepository users = mock(UserRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private UserProfileService service;

    @BeforeEach
    void setUp() {
        service = new UserProfileService(currentUser, users, clock);
        when(currentUser.currentUserId()).thenReturn(42);
    }

    @Test
    void completesProfileAndRecordsExplicitConsentFalse() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("Runner")).thenReturn(false);

        UserProfileResponse response = service.completeProfile(request("Runner", (short) 2000,
                "165.5", "55.3", false));

        assertThat(user.isProfileCompleted()).isTrue();
        assertThat(user.isConsentGranted()).isFalse();
        assertThat(user.getConsentUpdatedAt()).isEqualTo(NOW);
        assertThat(response.heartRateConsent()).isFalse();
        verify(users).saveAndFlush(user);
    }

    @ParameterizedTest
    @ValueSource(strings = {"168", "168.0", "168.50"})
    void normalizesInitialProfileHeightToOneDecimalPlace(String height) {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("Runner")).thenReturn(false);

        service.completeProfile(request("Runner", (short) 2000, height, "55.00", true));

        assertThat(user.getHeightCm()).isEqualByComparingTo(height);
        assertThat(user.getHeightCm().scale()).isEqualTo(1);
        assertThat(user.getWeightKg().scale()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"55", "55.0", "55.00"})
    void normalizesInitialProfileWeightToOneDecimalPlace(String weight) {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("Runner")).thenReturn(false);

        service.completeProfile(request("Runner", (short) 2000, "168", weight, true));

        assertThat(user.getHeightCm()).isEqualByComparingTo("168.0");
        assertThat(user.getHeightCm().scale()).isEqualTo(1);
        assertThat(user.getWeightKg()).isEqualByComparingTo(weight);
        assertThat(user.getWeightKg().scale()).isEqualTo(1);
    }

    @Test
    void rejectsInitialProfileHeightWithExcessPrecision() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalid(request("Runner", (short) 2000, "168.55", "55.0", true));

        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void rejectsInitialProfileWeightWithExcessPrecision() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalid(request("Runner", (short) 2000, "168.0", "55.12", true));

        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void returnsCompletedProfile() {
        User user = User.createGoogleUser("google-sub", NOW);
        user.completeProfile("Runner", (short) 2000, new BigDecimal("165.5"),
                new BigDecimal("55.3"), true, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        UserProfileResponse response = service.getMyProfile();

        assertThat(response.nickname()).isEqualTo("Runner");
        assertThat(response.birthYear()).isEqualTo((short) 2000);
        assertThat(response.heightCm()).isEqualByComparingTo("165.5");
        assertThat(response.weightKg()).isEqualByComparingTo("55.3");
        assertThat(response.profileCompleted()).isTrue();
        assertThat(response.heartRateConsent()).isTrue();
        assertThat(response.consentUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void returnsIncompleteProfileWithNullableFieldsUnset() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        UserProfileResponse response = service.getMyProfile();

        assertThat(response.profileCompleted()).isFalse();
        assertThat(response.nickname()).isNull();
        assertThat(response.birthYear()).isNull();
        assertThat(response.heightCm()).isNull();
        assertThat(response.weightKg()).isNull();
        assertThat(response.heartRateConsent()).isFalse();
        assertThat(response.consentUpdatedAt()).isNull();
    }

    @Test
    void returnsAvailableWhenNoOtherUserUsesNickname() {
        when(users.existsByNicknameIgnoreCaseExcludingUser("Runner", 42)).thenReturn(false);

        NicknameAvailabilityResponse response = service.checkNicknameAvailability("Runner");

        assertThat(response.available()).isTrue();
        verify(users).existsByNicknameIgnoreCaseExcludingUser("Runner", 42);
    }

    @Test
    void returnsAvailableForOwnNicknameRegardlessOfCase() {
        when(users.existsByNicknameIgnoreCaseExcludingUser("rUnNeR", 42)).thenReturn(false);

        assertThat(service.checkNicknameAvailability("rUnNeR").available()).isTrue();
    }

    @Test
    void returnsUnavailableWhenAnotherUserUsesNicknameIgnoringCase() {
        when(users.existsByNicknameIgnoreCaseExcludingUser("RUNNER", 42)).thenReturn(true);

        assertThat(service.checkNicknameAvailability("RUNNER").available()).isFalse();
    }

    @Test
    void changesNicknameAndReturnsUpdatedAt() {
        User user = User.createGoogleUser("google-sub", NOW);
        user.completeProfile("Runner", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("60.0"), true, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCaseExcludingUser("NewRun", 42)).thenReturn(false);

        var response = service.changeNickname(new ChangeNicknameRequest("NewRun"));

        assertThat(response.nickname()).isEqualTo("NewRun");
        assertThat(response.updatedAt()).isEqualTo(NOW);
        verify(users).saveAndFlush(user);
    }

    @Test
    void sameNicknameReturnsWithoutSaving() {
        User user = User.createGoogleUser("google-sub", NOW);
        user.completeProfile("Runner", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("60.0"), true, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        var response = service.changeNickname(new ChangeNicknameRequest("Runner"));

        assertThat(response.nickname()).isEqualTo("Runner");
        assertThat(response.updatedAt()).isEqualTo(NOW);
        verify(users, never()).existsByNicknameIgnoreCaseExcludingUser(any(), any());
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void casingOnlyChangeIsAllowedForOwnNickname() {
        User user = User.createGoogleUser("google-sub", NOW);
        user.completeProfile("Runner", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("60.0"), true, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCaseExcludingUser("runner", 42)).thenReturn(false);

        var response = service.changeNickname(new ChangeNicknameRequest("runner"));

        assertThat(response.nickname()).isEqualTo("runner");
        verify(users).saveAndFlush(user);
    }

    @Test
    void rejectsNicknameChangeBeforeProfileCompletion() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.changeNickname(new ChangeNicknameRequest("Runner")))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.PROFILE_INCOMPLETE);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void rejectsDuplicateNicknameFromAnotherUser() {
        User user = User.createGoogleUser("google-sub", NOW);
        user.completeProfile("Current", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("60.0"), true, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCaseExcludingUser("Runner", 42)).thenReturn(true);

        assertThatThrownBy(() -> service.changeNickname(new ChangeNicknameRequest("Runner")))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.NICKNAME_ALREADY_IN_USE);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void updatesOnlyFieldsIncludedInBodyProfileRequest() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        UserProfileResponse response = service.updateBodyProfile(body("{\"height_cm\":168.5}"));

        assertThat(response.birthYear()).isEqualTo((short) 2000);
        assertThat(response.heightCm()).isEqualByComparingTo("168.5");
        assertThat(response.weightKg()).isEqualByComparingTo("60.0");
        verify(users).saveAndFlush(user);
    }

    @Test
    void updatesTwoAndThreeBodyProfileFields() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        service.updateBodyProfile(body("{\"birth_year\":2001,\"weight_kg\":61.5}"));
        assertThat(user.getBirthYear()).isEqualTo((short) 2001);
        assertThat(user.getHeightCm()).isEqualByComparingTo("165.0");
        assertThat(user.getWeightKg()).isEqualByComparingTo("61.5");

        service.updateBodyProfile(body("{\"birth_year\":2002,\"height_cm\":170.0,\"weight_kg\":62.0}"));
        assertThat(user.getBirthYear()).isEqualTo((short) 2002);
        assertThat(user.getHeightCm()).isEqualByComparingTo("170.0");
        assertThat(user.getWeightKg()).isEqualByComparingTo("62.0");
    }

    @Test
    void skipsSaveWhenAllIncludedValuesAreUnchanged() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        UserProfileResponse response = service.updateBodyProfile(body(
                "{\"birth_year\":2000,\"height_cm\":165.0,\"weight_kg\":60.0}"));

        assertThat(response.updatedAt()).isEqualTo(NOW);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void treatsTrailingZeroNumericValuesAsUnchanged() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        service.updateBodyProfile(body("{\"height_cm\":165.00,\"weight_kg\":60.00}"));

        verify(users, never()).saveAndFlush(any());
        assertThat(user.getHeightCm()).isEqualByComparingTo("165.0");
        assertThat(user.getWeightKg()).isEqualByComparingTo("60.0");
    }

    @Test
    void normalizesChangedBodyNumbersToOneDecimalPlace() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        service.updateBodyProfile(body("{\"height_cm\":168,\"weight_kg\":300.0}"));

        assertThat(user.getHeightCm()).isEqualByComparingTo("168.0");
        assertThat(user.getHeightCm().scale()).isEqualTo(1);
        assertThat(user.getWeightKg()).isEqualByComparingTo("300.0");
        assertThat(user.getWeightKg().scale()).isEqualTo(1);
    }

    @Test
    void rejectsUnknownBodyProfileProperties() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalidBody("{\"weight\":55.0}");
        assertInvalidBody("{\"birth_year\":2000,\"weight\":55.0}");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void rejectsEmptyBodyAndExplicitNull() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalidBody("{}");
        assertInvalidBody("{\"height_cm\":null}");
        assertInvalidBody("{\"birth_year\":2000,\"weight_kg\":null}");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void rejectsWrongJsonTypesAndExcessPrecision() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalidBody("{\"birth_year\":\"2000\"}");
        assertInvalidBody("{\"birth_year\":2000.5}");
        assertInvalidBody("{\"height_cm\":\"168.5\"}");
        assertInvalidBody("{\"weight_kg\":55.12}");
        assertInvalidBody("{\"height_cm\":168.55}");
    }

    @Test
    void acceptsTrailingZeroPrecisionAndBoundaryValues() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        service.updateBodyProfile(body("{\"birth_year\":1900,\"height_cm\":50.00,\"weight_kg\":300.00}"));
        assertThat(user.getBirthYear()).isEqualTo((short) 1900);
        assertThat(user.getHeightCm()).isEqualByComparingTo("50.00");
        assertThat(user.getWeightKg()).isEqualByComparingTo("300.00");

        service.updateBodyProfile(body("{\"birth_year\":2026,\"height_cm\":250.0,\"weight_kg\":10.0}"));
        assertThat(user.getBirthYear()).isEqualTo((short) 2026);
        assertThat(user.getHeightCm()).isEqualByComparingTo("250.0");
        assertThat(user.getWeightKg()).isEqualByComparingTo("10.0");
    }

    @Test
    void rejectsBodyProfileValuesOutsideRanges() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalidBody("{\"birth_year\":1899}");
        assertInvalidBody("{\"birth_year\":2027}");
        assertInvalidBody("{\"height_cm\":49.9}");
        assertInvalidBody("{\"height_cm\":250.1}");
        assertInvalidBody("{\"weight_kg\":9.9}");
        assertInvalidBody("{\"weight_kg\":300.1}");
    }

    @Test
    void rejectsBodyProfileUpdateBeforeProfileCompletion() {
        User user = User.createGoogleUser("google-incomplete", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.updateBodyProfile(body("{\"height_cm\":168.5}")))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.PROFILE_INCOMPLETE);
    }

    @Test
    void changesHeartRateConsentAndUsesConsentUpdatedAtInResponse() {
        User user = completedUser();
        user.changeHeartRateConsent(false, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        var response = service.updateHeartRateConsent(consent("true"));

        assertThat(response.granted()).isTrue();
        assertThat(response.updatedAt()).isEqualTo(NOW);
        assertThat(user.isConsentGranted()).isTrue();
        assertThat(user.getConsentUpdatedAt()).isEqualTo(NOW);
        verify(users).saveAndFlush(user);
    }

    @Test
    void changesHeartRateConsentFromTrueToFalse() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        var response = service.updateHeartRateConsent(consent("false"));

        assertThat(response.granted()).isFalse();
        assertThat(response.updatedAt()).isEqualTo(NOW);
        verify(users).saveAndFlush(user);
    }

    @Test
    void repeatedHeartRateConsentValueDoesNotSaveOrChangeTimestamp() {
        User user = completedUser();
        when(users.findById(42)).thenReturn(Optional.of(user));

        var response = service.updateHeartRateConsent(consent("true"));

        assertThat(response.granted()).isTrue();
        assertThat(response.updatedAt()).isEqualTo(NOW);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void unchangedConsentWithMissingTimestampDoesNotCreateOne() throws Exception {
        User user = completedUser();
        var timestamp = User.class.getDeclaredField("consentUpdatedAt");
        timestamp.setAccessible(true);
        timestamp.set(user, null);
        when(users.findById(42)).thenReturn(Optional.of(user));

        var unchanged = service.updateHeartRateConsent(consent("true"));

        assertThat(unchanged.updatedAt()).isNull();
        verify(users, never()).saveAndFlush(any());

        var changed = service.updateHeartRateConsent(consent("false"));
        assertThat(changed.updatedAt()).isEqualTo(NOW);
        verify(users).saveAndFlush(user);
    }

    @Test
    void rejectsNonBooleanHeartRateConsentRequests() {
        when(users.findById(42)).thenReturn(Optional.of(completedUser()));

        assertInvalidConsent(null);
        assertInvalidConsent(consent("{}"));
        assertInvalidConsent(consent("{\"granted\":null}"));
        assertInvalidConsent(consent("{\"granted\":\"true\"}"));
        assertInvalidConsent(consent("{\"granted\":1}"));
        assertInvalidConsent(consent("{\"granted\":[]}"));
        assertInvalidConsent(consent("{\"granted\":{}}"));
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void rejectsHeartRateConsentUpdateBeforeProfileCompletion() {
        User user = User.createGoogleUser("google-consent-incomplete", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.updateHeartRateConsent(consent("true")))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.PROFILE_INCOMPLETE);
    }

    private User completedUser() {
        User user = User.createGoogleUser("google-body-" + System.nanoTime(), NOW);
        user.completeProfile("BodyRunner", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("60.0"), true, NOW);
        return user;
    }

    private static UpdateBodyProfileRequest body(String json) {
        try {
            JsonNode root = new ObjectMapper().readTree(json);
            return new ObjectMapper().treeToValue(root, UpdateBodyProfileRequest.class);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private void assertInvalidBody(String json) {
        assertThatThrownBy(() -> service.updateBodyProfile(body(json)))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    private static HeartRateConsentRequest consent(String json) {
        try {
            JsonNode root = new ObjectMapper().readTree(json);
            return new HeartRateConsentRequest(root.isObject() ? root.get("granted") : root);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private void assertInvalidConsent(HeartRateConsentRequest request) {
        assertThatThrownBy(() -> service.updateHeartRateConsent(request))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void mapsNicknameUniqueRaceButRethrowsOtherDataIntegrityViolation() {
        User user = User.createGoogleUser("google-sub", NOW);
        user.completeProfile("Current", (short) 2000, new BigDecimal("165.0"),
                new BigDecimal("60.0"), true, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCaseExcludingUser("Runner", 42)).thenReturn(false);
        ConstraintViolationException constraint = new ConstraintViolationException(
                "duplicate nickname", new java.sql.SQLException(), "public.uq_users_nickname_normalized");
        when(users.saveAndFlush(user)).thenThrow(new DataIntegrityViolationException("duplicate", constraint));

        assertThatThrownBy(() -> service.changeNickname(new ChangeNicknameRequest("Runner")))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.NICKNAME_ALREADY_IN_USE);

        DataIntegrityViolationException other = new DataIntegrityViolationException("other constraint");
        doThrow(other).when(users).saveAndFlush(user);
        assertThatThrownBy(() -> service.changeNickname(new ChangeNicknameRequest("Another")))
                .isSameAs(other);
    }

    @Test
    void rejectsInvalidNicknameBeforeRepositoryLookup() {
        assertThatThrownBy(() -> service.checkNicknameAvailability("Runner 1"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.INVALID_REQUEST);
        verifyNoInteractions(users);
    }

    @Test
    void acceptsOneToEightCharacterNickname() {
        when(users.existsByNicknameIgnoreCaseExcludingUser(any(), eq(42))).thenReturn(false);

        assertThat(service.checkNicknameAvailability("가").available()).isTrue();
        assertThat(service.checkNicknameAvailability("Runner12").available()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Runner999", "runner!", "미 지"})
    void rejectsInvalidAvailabilityNicknames(String nickname) {
        assertThatThrownBy(() -> service.checkNicknameAvailability(nickname))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void rejectsMissingOrInactiveUserWhenReadingProfile() {
        when(users.findById(42)).thenReturn(Optional.empty());
        assertThatThrownBy(service::getMyProfile)
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.UNAUTHORIZED);

        User inactive = User.createGoogleUser("inactive", NOW);
        inactive.deactivate();
        when(users.findById(42)).thenReturn(Optional.of(inactive));
        assertThatThrownBy(service::getMyProfile)
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.USER_INACTIVE);
    }

    @Test
    void completesProfileWithConsentTrue() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("러너123")).thenReturn(false);

        UserProfileResponse response = service.completeProfile(request("러너123", (short) 1900,
                "50.0", "300.0", true));

        assertThat(response.nickname()).isEqualTo("러너123");
        assertThat(response.heartRateConsent()).isTrue();
        assertThat(user.getBirthYear()).isEqualTo((short) 1900);
        assertThat(user.getHeightCm()).isEqualByComparingTo("50.0");
        assertThat(user.getWeightKg()).isEqualByComparingTo("300.0");
    }

    @Test
    void rejectsAlreadyCompletedProfileWithoutChangingIt() {
        User user = User.createGoogleUser("google-sub", NOW);
        user.completeProfile("Existing", (short) 2000, new BigDecimal("170.0"),
                new BigDecimal("70.0"), true, NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.completeProfile(request("NewName", (short) 2001,
                "165.0", "60.0", false)))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.PROFILE_ALREADY_COMPLETED);
        assertThat(user.getNickname()).isEqualTo("Existing");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void rejectsCaseInsensitiveDuplicateNickname() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("runner")).thenReturn(true);

        assertThatThrownBy(() -> service.completeProfile(request("runner", (short) 2000,
                "165.0", "60.0", true)))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.NICKNAME_ALREADY_IN_USE);
        verify(users, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "uq_users_nickname_normalized",
            "UQ_USERS_NICKNAME_NORMALIZED",
            "public.uq_users_nickname_normalized",
            "\"uq_users_nickname_normalized\"",
            "\"public\".\"UQ_USERS_NICKNAME_NORMALIZED\"",
            "uq_users_nickname_ci",
            "UQ_USERS_NICKNAME_CI",
            "public.uq_users_nickname_ci",
            "\"public\".\"UQ_USERS_NICKNAME_CI\""
    })
    void mapsCurrentAndLegacyNicknameUniqueConstraintsToConflict(String constraintName) {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("Runner")).thenReturn(false);
        ConstraintViolationException violation = new ConstraintViolationException(
                "duplicate nickname", new java.sql.SQLException(), constraintName);
        when(users.saveAndFlush(user)).thenThrow(new DataIntegrityViolationException("duplicate nickname", violation));

        assertThatThrownBy(() -> service.completeProfile(request("Runner", (short) 2000,
                "165.0", "60.0", true)))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.NICKNAME_ALREADY_IN_USE);
    }

    @Test
    void rethrowsUnrelatedDataIntegrityViolation() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("Runner")).thenReturn(false);
        DataIntegrityViolationException violation = new DataIntegrityViolationException("other constraint");
        when(users.saveAndFlush(user)).thenThrow(violation);

        assertThatThrownBy(() -> service.completeProfile(request("Runner", (short) 2000,
                "165.0", "60.0", true)))
                .isSameAs(violation);
    }

    @Test
    void rejectsBirthYearOutsideDynamicRange() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalid(request("Runner", (short) 1899, "165.0", "60.0", true));
        assertInvalid(request("Runner", (short) 2027, "165.0", "60.0", true));
    }

    @Test
    void rejectsHeightAndWeightOutsideRanges() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalid(request("Runner", (short) 2000, "49.9", "60.0", true));
        assertInvalid(request("Runner", (short) 2000, "250.1", "60.0", true));
        assertInvalid(request("Runner", (short) 2000, "165.0", "9.9", true));
        assertInvalid(request("Runner", (short) 2000, "165.0", "300.1", true));
    }

    @Test
    void rejectsNicknameWhitespaceSpecialCharactersAndExcessLength() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));

        assertInvalid(request("미 지", (short) 2000, "165.0", "60.0", true));
        assertInvalid(request("runner!", (short) 2000, "165.0", "60.0", true));
        assertInvalid(request("Runner999", (short) 2000, "165.0", "60.0", true));
    }

    @Test
    void acceptsCurrentYearAsBirthYear() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase("Runner")).thenReturn(false);

        service.completeProfile(request("Runner", (short) 2026, "165.0", "60.0", true));

        assertThat(user.isProfileCompleted()).isTrue();
    }

    @Test
    void acceptsOneToEightCharacterAllowedNickname() {
        User user = User.createGoogleUser("google-sub", NOW);
        when(users.findById(42)).thenReturn(Optional.of(user));
        when(users.existsByNicknameIgnoreCase(any())).thenReturn(false);

        service.completeProfile(request("가", (short) 2000, "165.0", "60.0", true));
        User second = User.createGoogleUser("google-sub-2", NOW);
        when(users.findById(42)).thenReturn(Optional.of(second));
        service.completeProfile(request("Runner12", (short) 2000, "165.0", "60.0", true));
    }

    private void assertInvalid(CompleteProfileRequest request) {
        assertThatThrownBy(() -> service.completeProfile(request))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    private static CompleteProfileRequest request(String nickname, Short birthYear, String height, String weight,
                                                   boolean consent) {
        return new CompleteProfileRequest(nickname, birthYear, new BigDecimal(height), new BigDecimal(weight), consent);
    }
}

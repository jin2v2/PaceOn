package com.isixs.paceon.api.user.service;

import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.api.user.dto.CompleteProfileRequest;
import com.isixs.paceon.api.user.dto.ChangeNicknameRequest;
import com.isixs.paceon.api.user.dto.HeartRateConsentRequest;
import com.isixs.paceon.api.user.dto.HeartRateConsentResponse;
import com.isixs.paceon.api.user.dto.NicknameAvailabilityResponse;
import com.isixs.paceon.api.user.dto.NicknameUpdateResponse;
import com.isixs.paceon.api.user.dto.UpdateBodyProfileRequest;
import com.isixs.paceon.api.user.dto.UserProfileResponse;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.Year;
import java.util.Objects;
import java.util.Set;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserProfileService {
    private static final Set<String> NICKNAME_UNIQUE_CONSTRAINTS = Set.of(
            "uq_users_nickname_normalized",
            "uq_users_nickname_ci"
    );
    private static final BigDecimal MIN_HEIGHT_CM = new BigDecimal("50.0");
    private static final BigDecimal MAX_HEIGHT_CM = new BigDecimal("250.0");
    private static final BigDecimal MIN_WEIGHT_KG = new BigDecimal("10.0");
    private static final BigDecimal MAX_WEIGHT_KG = new BigDecimal("300.0");

    private final CurrentUserProvider currentUser;
    private final UserRepository users;
    private final Clock clock;

    public UserProfileService(CurrentUserProvider currentUser, UserRepository users, Clock clock) {
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
    }

    @Transactional
    public UserProfileResponse completeProfile(CompleteProfileRequest request) {
        int userId = currentUser.currentUserId();
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!user.isActive()) {
            throw new ApiException(ErrorCode.USER_INACTIVE);
        }
        if (user.isProfileCompleted()) {
            throw new ApiException(ErrorCode.PROFILE_ALREADY_COMPLETED);
        }
        validateRequest(request);
        validateBirthYear(request.birthYear());
        BigDecimal heightCm = normalizeBodyNumber(request.heightCm(), MIN_HEIGHT_CM, MAX_HEIGHT_CM);
        BigDecimal weightKg = normalizeBodyNumber(request.weightKg(), MIN_WEIGHT_KG, MAX_WEIGHT_KG);
        if (users.existsByNicknameIgnoreCase(request.nickname())) {
            throw new ApiException(ErrorCode.NICKNAME_ALREADY_IN_USE);
        }

        Instant completedAt = clock.instant();
        user.completeProfile(request.nickname(), request.birthYear(), heightCm, weightKg,
                request.heartRateConsent(), completedAt);
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (isNicknameConstraintViolation(exception)) {
                throw new ApiException(ErrorCode.NICKNAME_ALREADY_IN_USE);
            }
            throw exception;
        }
        return UserProfileResponse.from(user);
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getMyProfile() {
        int userId = currentUser.currentUserId();
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!user.isActive()) {
            throw new ApiException(ErrorCode.USER_INACTIVE);
        }
        return UserProfileResponse.from(user);
    }

    @Transactional(readOnly = true)
    public NicknameAvailabilityResponse checkNicknameAvailability(String nickname) {
        validateNickname(nickname);
        int userId = currentUser.currentUserId();
        boolean duplicated = users.existsByNicknameIgnoreCaseExcludingUser(nickname, userId);
        return new NicknameAvailabilityResponse(!duplicated);
    }

    @Transactional
    public NicknameUpdateResponse changeNickname(ChangeNicknameRequest request) {
        int userId = currentUser.currentUserId();
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!user.isActive()) {
            throw new ApiException(ErrorCode.USER_INACTIVE);
        }
        if (!user.isProfileCompleted()) {
            throw new ApiException(ErrorCode.PROFILE_INCOMPLETE);
        }

        if (request == null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        validateNickname(request.nickname());
        if (request.nickname().equals(user.getNickname())) {
            return new NicknameUpdateResponse(user.getNickname(), user.getUpdatedAt());
        }
        if (users.existsByNicknameIgnoreCaseExcludingUser(request.nickname(), userId)) {
            throw new ApiException(ErrorCode.NICKNAME_ALREADY_IN_USE);
        }

        user.changeNickname(request.nickname());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (isNicknameConstraintViolation(exception)) {
                throw new ApiException(ErrorCode.NICKNAME_ALREADY_IN_USE);
            }
            throw exception;
        }
        return new NicknameUpdateResponse(user.getNickname(), user.getUpdatedAt());
    }

    @Transactional
    public UserProfileResponse updateBodyProfile(UpdateBodyProfileRequest request) {
        int userId = currentUser.currentUserId();
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!user.isActive()) {
            throw new ApiException(ErrorCode.USER_INACTIVE);
        }
        if (!user.isProfileCompleted()) {
            throw new ApiException(ErrorCode.PROFILE_INCOMPLETE);
        }
        if (request == null || request.hasUnknownProperties()
                || (request.birthYear() == null
                && request.heightCm() == null && request.weightKg() == null)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        Short birthYear = parseBirthYear(request.birthYear());
        BigDecimal heightCm = parseBodyNumber(request.heightCm(), MIN_HEIGHT_CM, MAX_HEIGHT_CM);
        BigDecimal weightKg = parseBodyNumber(request.weightKg(), MIN_WEIGHT_KG, MAX_WEIGHT_KG);

        Short nextBirthYear = birthYear != null ? birthYear : user.getBirthYear();
        BigDecimal nextHeightCm = heightCm != null ? heightCm : user.getHeightCm();
        BigDecimal nextWeightKg = weightKg != null ? weightKg : user.getWeightKg();
        boolean changed = !Objects.equals(user.getBirthYear(), nextBirthYear)
                || !sameDecimal(user.getHeightCm(), nextHeightCm)
                || !sameDecimal(user.getWeightKg(), nextWeightKg);
        if (!changed) {
            return UserProfileResponse.from(user);
        }

        user.updateBodyProfile(nextBirthYear, nextHeightCm, nextWeightKg);
        users.saveAndFlush(user);
        return UserProfileResponse.from(user);
    }

    @Transactional
    public HeartRateConsentResponse updateHeartRateConsent(HeartRateConsentRequest request) {
        int userId = currentUser.currentUserId();
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (!user.isActive()) {
            throw new ApiException(ErrorCode.USER_INACTIVE);
        }
        if (!user.isProfileCompleted()) {
            throw new ApiException(ErrorCode.PROFILE_INCOMPLETE);
        }
        if (request == null || request.granted() == null
                || request.granted().isNull() || !request.granted().isBoolean()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        boolean granted = request.granted().booleanValue();
        if (user.isConsentGranted() != granted) {
            user.changeHeartRateConsent(granted, clock.instant());
            users.saveAndFlush(user);
        }
        return new HeartRateConsentResponse(user.isConsentGranted(), user.getConsentUpdatedAt());
    }

    private void validateBirthYear(Short birthYear) {
        int currentYear = Year.now(clock).getValue();
        if (birthYear < 1900 || birthYear > currentYear) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private Short parseBirthYear(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isNull() || !node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        int value = node.intValue();
        if (value < Short.MIN_VALUE || value > Short.MAX_VALUE) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        Short birthYear = (short) value;
        validateBirthYear(birthYear);
        return birthYear;
    }

    private BigDecimal parseBodyNumber(JsonNode node, BigDecimal minimum, BigDecimal maximum) {
        if (node == null) {
            return null;
        }
        if (node.isNull() || !node.isNumber()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        return normalizeBodyNumber(node.decimalValue(), minimum, maximum);
    }

    private BigDecimal normalizeBodyNumber(BigDecimal original, BigDecimal minimum, BigDecimal maximum) {
        BigDecimal stripped = original.stripTrailingZeros();
        if (stripped.scale() > 1) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        if (original.compareTo(minimum) < 0 || original.compareTo(maximum) > 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        try {
            return original.setScale(1, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private boolean sameDecimal(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    private void validateRequest(CompleteProfileRequest request) {
        if (request == null || request.birthYear() == null || request.heightCm() == null || request.weightKg() == null
                || request.heartRateConsent() == null
                ) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        validateNickname(request.nickname());
    }

    private void validateNickname(String nickname) {
        if (nickname == null || nickname.length() < 1
                || nickname.length() > 8
                || !nickname.matches("^[가-힣A-Za-z0-9]+$")) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private boolean isNicknameConstraintViolation(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return NICKNAME_UNIQUE_CONSTRAINTS.contains(normalizeConstraintName(violation.getConstraintName()));
            }
            cause = cause.getCause();
        }
        return false;
    }

    private String normalizeConstraintName(String constraintName) {
        if (constraintName == null) {
            return null;
        }
        String normalized = constraintName.trim().replace("\"", "");
        int separator = normalized.lastIndexOf('.');
        if (separator >= 0) {
            normalized = normalized.substring(separator + 1);
        }
        return normalized.toLowerCase(java.util.Locale.ROOT);
    }
}

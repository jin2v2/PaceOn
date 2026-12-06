package com.isixs.paceon.api.user.controller;

import com.isixs.paceon.api.common.response.ApiResponse;
import com.isixs.paceon.api.user.dto.CompleteProfileRequest;
import com.isixs.paceon.api.user.dto.ChangeNicknameRequest;
import com.isixs.paceon.api.user.dto.HeartRateConsentRequest;
import com.isixs.paceon.api.user.dto.HeartRateConsentResponse;
import com.isixs.paceon.api.user.dto.NicknameAvailabilityResponse;
import com.isixs.paceon.api.user.dto.NicknameUpdateResponse;
import com.isixs.paceon.api.user.dto.UpdateBodyProfileRequest;
import com.isixs.paceon.api.user.dto.UserProfileResponse;
import com.isixs.paceon.api.user.service.WithdrawUserService;
import com.isixs.paceon.api.user.service.UserProfileService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
public class UserController {
    private final WithdrawUserService withdraw;
    private final UserProfileService profiles;

    public UserController(WithdrawUserService withdraw, UserProfileService profiles) {
        this.withdraw = withdraw;
        this.profiles = profiles;
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> withdraw() {
        withdraw.withdraw();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public ApiResponse<UserProfileResponse> getMyProfile() {
        return new ApiResponse<>(profiles.getMyProfile());
    }

    @GetMapping("/nickname/availability")
    public ApiResponse<NicknameAvailabilityResponse> checkNicknameAvailability(
            @RequestParam("nickname") String nickname) {
        return new ApiResponse<>(profiles.checkNicknameAvailability(nickname));
    }

    @PatchMapping("/me/nickname")
    public ApiResponse<NicknameUpdateResponse> changeNickname(
            @Valid @RequestBody ChangeNicknameRequest request) {
        return new ApiResponse<>(profiles.changeNickname(request));
    }

    @PatchMapping("/me/body-profile")
    public ApiResponse<UserProfileResponse> updateBodyProfile(
            @RequestBody UpdateBodyProfileRequest request) {
        return new ApiResponse<>(profiles.updateBodyProfile(request));
    }

    @PatchMapping("/me/consents/heart-rate")
    public ApiResponse<HeartRateConsentResponse> updateHeartRateConsent(
            @RequestBody HeartRateConsentRequest request) {
        return new ApiResponse<>(profiles.updateHeartRateConsent(request));
    }

    @PutMapping("/me/profile")
    public ApiResponse<UserProfileResponse> completeProfile(
            @Valid @RequestBody CompleteProfileRequest request) {
        return new ApiResponse<>(profiles.completeProfile(request));
    }
}

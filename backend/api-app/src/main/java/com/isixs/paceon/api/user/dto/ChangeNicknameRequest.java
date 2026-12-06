package com.isixs.paceon.api.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ChangeNicknameRequest(
        @NotBlank
        @Size(min = 1, max = 8)
        @Pattern(regexp = "^[가-힣A-Za-z0-9]+$")
        String nickname
) {
}

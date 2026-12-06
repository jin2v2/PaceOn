package com.isixs.paceon.api.user.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;

public record NicknameUpdateResponse(
        String nickname,
        @JsonProperty("updated_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant updatedAt
) {
}

package com.isixs.paceon.api.aicomment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.aicomment.entity.UserNextSuggestion;

import java.time.Instant;

/**
 * 존과 시간은 룰이 정하고 문장만 LLM 이 쓴다.
 *
 * <p>{@code reason} 은 룰이 이유를 주지 않은 날에는 없다. 앱은 있으면 이어 붙이고
 * 없으면 {@code action} 만 보여준다.
 */
public record NextSuggestion(
        @JsonProperty("zone_label")
        String zoneLabel,

        Integer minutes,

        String reason,

        String action,

        @JsonProperty("generated_at")
        Instant generatedAt
) {

    public static NextSuggestion from(UserNextSuggestion suggestion) {
        return new NextSuggestion(
                suggestion.getZoneLabel(),
                suggestion.getMinutes(),
                suggestion.getReason(),
                suggestion.getAction(),
                suggestion.getGeneratedAt()
        );
    }
}

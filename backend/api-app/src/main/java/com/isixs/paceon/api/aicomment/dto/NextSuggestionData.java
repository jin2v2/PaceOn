package com.isixs.paceon.api.aicomment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 다음 세션 제안.
 *
 * <p>제안이 없으면 {@code next_suggestion} 이 {@code null} 이고, 앱은 기존 기본값으로
 * 설문을 띄운다. 오류가 아니다.
 */
public record NextSuggestionData(
        @JsonProperty("next_suggestion")
        NextSuggestion nextSuggestion
) {

    public static NextSuggestionData empty() {
        return new NextSuggestionData(null);
    }
}

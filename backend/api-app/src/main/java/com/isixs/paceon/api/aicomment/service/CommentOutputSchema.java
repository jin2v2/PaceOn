package com.isixs.paceon.api.aicomment.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 입력에 맞춰 출력 스키마의 칸을 깎는다.
 *
 * <p>근거가 없는 칸은 아예 만들지 않는다. "빈 칸은 null 로 두세요"를 프롬프트로 부탁하면
 * 모델이 자주 어긴다. 실제로 프롬프트를 세 번 고쳤을 때 1회 통과율이 8/9 에서 7/9 로
 * 오히려 나빠졌고, 스키마에서 칸을 빼자 9/9 가 됐다.
 *
 * <p>입력 설계(§2-1)와 같은 원리를 출력에 적용한 것이다. 칸이 없으면 채울 수가 없다.
 */
public final class CommentOutputSchema {

    private CommentOutputSchema() {
    }

    /** OpenAI {@code response_format.json_schema.schema} 로 그대로 넣는다. */
    public static Map<String, Object> of(Map<String, Object> input) {
        Map<String, Object> sections = new LinkedHashMap<>();
        sections.put("today", nullableString());
        sections.put("character", nullableString());
        if (input.containsKey("vs_usual")) {
            sections.put("vs_usual", nullableString());
        }
        if (input.containsKey("trend")) {
            sections.put("trend", nullableString());
        }

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("headline", Map.of("type", "string"));
        properties.put("sections", object(sections));

        Map<String, Object> nextSession = asMap(input.get("next_session"));
        if (nextSession != null) {
            // 근거는 reason_keys 가 있을 때만 칸을 준다. 칸을 열어 두면
            // "최근 48시간 안에 강한 러닝이 있었으니" 처럼 없는 훈련 이력을 지어낸다.
            if (nextSession.get("reason_keys") != null) {
                properties.put("suggestion_reason", Map.of("type", "string"));
            }
            properties.put("suggestion_action", Map.of("type", "string"));
        }

        return object(properties);
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("required", new ArrayList<>(properties.keySet()));
        schema.put("properties", properties);
        return schema;
    }

    private static Map<String, Object> nullableString() {
        return Map.of("type", List.of("string", "null"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }
}

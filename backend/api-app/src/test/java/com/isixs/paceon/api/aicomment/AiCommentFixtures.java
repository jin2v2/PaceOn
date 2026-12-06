package com.isixs.paceon.api.aicomment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;

/**
 * 참조 구현이 만든 픽스처를 읽는다.
 *
 * <p>{@code data/ai-comment-eval/build_samples.py} 가 만든 것을 그대로 옮겨 왔다.
 * 다시 만들려면 그 스크립트를 실행한 뒤 {@code fixtures/} 를
 * {@code src/test/resources/aicomment/fixtures/} 로 복사한다.
 */
public final class AiCommentFixtures {

    public static final ObjectMapper MAPPER = new ObjectMapper();

    private AiCommentFixtures() {
    }

    public static JsonNode fixture(String scenario) {
        String path = "/aicomment/fixtures/" + scenario + ".json";
        try (InputStream stream = AiCommentFixtures.class.getResourceAsStream(path)) {
            if (stream == null) {
                throw new IllegalStateException("픽스처가 없습니다: " + path);
            }
            return MAPPER.readTree(stream);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** 해당 시나리오의 LLM 입력. 참조 구현의 출력이다. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> input(String scenario) {
        return MAPPER.convertValue(fixture(scenario).get("expected"), Map.class);
    }
}

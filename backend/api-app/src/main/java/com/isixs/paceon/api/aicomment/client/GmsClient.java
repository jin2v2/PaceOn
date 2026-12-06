package com.isixs.paceon.api.aicomment.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GMS 를 통해 LLM 을 호출한다. 구조화 출력은 스키마로 강제한다. */
@Component
public class GmsClient {

    private final GmsProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public GmsClient(GmsProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory(properties))
                .build();
    }

    /**
     * 대화를 보내고 응답 본문 문자열을 돌려준다.
     *
     * @param messages system/user/assistant 순서의 대화. 재시도 시 직전 응답과 지적이 이어 붙는다
     * @param schema   출력 스키마. 입력에 근거가 없는 칸은 빠져 있다
     */
    public String complete(List<ChatMessage> messages, Map<String, Object> schema) {
        Map<String, Object> jsonSchema = new LinkedHashMap<>();
        jsonSchema.put("name", "run_comment");
        jsonSchema.put("strict", true);
        jsonSchema.put("schema", schema);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.model());
        body.put("messages", messages.stream().map(ChatMessage::toPayload).toList());
        body.put("response_format", Map.of("type", "json_schema", "json_schema", jsonSchema));

        String response = restClient.post()
                .uri(properties.chatCompletionsUrl())
                .header("Authorization", "Bearer " + properties.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);

        return firstChoiceContent(response);
    }

    private String firstChoiceContent(String response) {
        try {
            JsonNode root = objectMapper.readTree(response);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isMissingNode() || content.isNull()) {
                throw new GmsCallException("GMS 응답에 content 가 없습니다: " + abbreviate(response));
            }
            return content.asText();
        } catch (GmsCallException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new GmsCallException("GMS 응답을 읽지 못했습니다: " + abbreviate(response), exception);
        }
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "<없음>";
        }
        return text.length() <= 300 ? text : text.substring(0, 300) + "…";
    }

    private static SimpleClientHttpRequestFactory requestFactory(GmsProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.timeout().toMillis());
        factory.setReadTimeout((int) properties.timeout().toMillis());
        return factory;
    }

    /** 대화 한 줄. */
    public record ChatMessage(String role, String content) {

        public static ChatMessage system(String content) {
            return new ChatMessage("system", content);
        }

        public static ChatMessage user(String content) {
            return new ChatMessage("user", content);
        }

        public static ChatMessage assistant(String content) {
            return new ChatMessage("assistant", content);
        }

        Map<String, Object> toPayload() {
            return Map.of("role", role, "content", content);
        }
    }
}

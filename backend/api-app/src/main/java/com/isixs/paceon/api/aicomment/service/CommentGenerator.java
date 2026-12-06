package com.isixs.paceon.api.aicomment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.aicomment.client.GmsCallException;
import com.isixs.paceon.api.aicomment.client.GmsClient;
import com.isixs.paceon.api.aicomment.client.GmsClient.ChatMessage;
import com.isixs.paceon.api.aicomment.client.GmsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 입력 하나로 코멘트를 만든다. 호출 · 검증 · 재시도를 한 자리에서 처리한다.
 *
 * <p>위반이 있으면 <b>무엇을 어겼는지 알려주고</b> 한 번 다시 시킨다. 같은 프롬프트로
 * 그냥 다시 던지면 같은 실수를 반복한다.
 */
@Service
public class CommentGenerator {

    private static final Logger log = LoggerFactory.getLogger(CommentGenerator.class);

    private static final int MAX_ATTEMPTS = 2;
    private static final List<String> SUGGESTION_FIELDS = List.of("suggestion_reason", "suggestion_action");

    private final GmsClient gmsClient;
    private final GmsProperties properties;
    private final CommentResponseValidator validator;
    private final ObjectMapper objectMapper;

    public CommentGenerator(
            GmsClient gmsClient,
            GmsProperties properties,
            CommentResponseValidator validator,
            ObjectMapper objectMapper
    ) {
        this.gmsClient = gmsClient;
        this.properties = properties;
        this.validator = validator;
        this.objectMapper = objectMapper;
    }

    public CommentGenerationResult generate(Map<String, Object> input) {
        Map<String, Object> schema = CommentOutputSchema.of(input);
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(systemPrompt()));
        messages.add(ChatMessage.user(toJson(input)));

        Map<String, Object> output = null;
        List<String> violations = List.of();

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String raw = gmsClient.complete(messages, schema);
            output = parse(raw);
            violations = output == null
                    ? List.of("응답을 JSON 으로 읽지 못했습니다.")
                    : validator.validate(input, output);

            if (violations.isEmpty()) {
                return result(output, List.of(), attempt);
            }
            if (attempt < MAX_ATTEMPTS) {
                messages.add(ChatMessage.assistant(raw));
                messages.add(ChatMessage.user(retryMessage(violations)));
            }
        }

        // 제안 관련 위반만 남았다면 제안만 버리고 해설은 살린다.
        // 제안이 없으면 앱이 기본값으로 설문을 띄우므로 사용자 가치가 큰 쪽을 지킨다.
        Map<String, Object> withoutSuggestion = withoutSuggestion(output);
        if (withoutSuggestion != null && validator.validate(input, withoutSuggestion, false).isEmpty()) {
            log.info("제안만 폐기하고 해설을 채택합니다. violations={}", violations);
            return result(withoutSuggestion, List.of(), MAX_ATTEMPTS);
        }

        log.warn("코멘트 생성에 실패했습니다. violations={}", violations);
        return new CommentGenerationResult(
                null, List.copyOf(violations), MAX_ATTEMPTS, properties.model(), properties.promptVersion());
    }

    // ---------------------------------------------------------------- 보조

    private CommentGenerationResult result(Map<String, Object> output, List<String> violations, int attempts) {
        return new CommentGenerationResult(
                output, violations, attempts, properties.model(), properties.promptVersion());
    }

    String retryMessage(List<String> violations) {
        StringBuilder message = new StringBuilder("직전 응답에 문제가 있습니다.\n\n");
        violations.forEach(violation -> message.append("- ").append(violation).append('\n'));
        message.append("\n같은 입력으로 다시 작성해 주세요.");
        return message.toString();
    }

    private Map<String, Object> withoutSuggestion(Map<String, Object> output) {
        if (output == null) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>(output);
        SUGGESTION_FIELDS.forEach(copy::remove);
        return copy;
    }

    private String systemPrompt() {
        String path = "aicomment/system_%s.txt".formatted(properties.promptVersion());
        try {
            return StreamUtils.copyToString(
                    new ClassPathResource(path).getInputStream(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("프롬프트를 읽지 못했습니다: " + path, exception);
        }
    }

    private String toJson(Map<String, Object> input) {
        try {
            return objectMapper.writeValueAsString(input);
        } catch (Exception exception) {
            throw new GmsCallException("입력을 JSON 으로 만들지 못했습니다.", exception);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(String raw) {
        try {
            return objectMapper.readValue(raw, Map.class);
        } catch (Exception exception) {
            log.debug("응답 JSON 파싱 실패", exception);
            return null;
        }
    }
}

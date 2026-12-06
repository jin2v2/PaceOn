package com.isixs.paceon.api.aicomment.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * GMS 호출 설정.
 *
 * <p>환경변수만 읽는다. API 키는 저장소에 두지 않으며, 값이 없으면 기능이 꺼진 것으로 본다.
 */
@Component
public class GmsProperties {

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final Duration timeout;
    private final String promptVersion;

    public GmsProperties(
            @Value("${GMS_BASE_URL:https://gms.ssafy.io/gmsapi}") String baseUrl,
            @Value("${GMS_API_KEY:}") String apiKey,
            @Value("${GMS_MODEL:gpt-5.4-mini}") String model,
            @Value("${GMS_TIMEOUT_SECONDS:30}") int timeoutSeconds,
            @Value("${AI_PROMPT_VERSION:v0.1}") String promptVersion
    ) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
        this.promptVersion = promptVersion;
    }

    /**
     * 채팅 완성 엔드포인트.
     *
     * <p>GMS 는 공급자별로 경로가 다르다. 지금 쓰는 모델이 OpenAI 계열이므로 그 경로만 만든다.
     * Claude·Gemini 로 바꾸려면 경로와 인증 헤더가 함께 달라진다.
     */
    public String chatCompletionsUrl() {
        String root = baseUrl.trim();
        while (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        if (root.endsWith("/chat/completions")) {
            return root;
        }
        if (!root.contains("api.openai.com")) {
            root = root + "/api.openai.com/v1";
        }
        return root + "/chat/completions";
    }

    public String apiKey() {
        return apiKey;
    }

    public String model() {
        return model;
    }

    public Duration timeout() {
        return timeout;
    }

    /** 저장할 때 함께 남긴다. 나중에 "왜 문장이 바뀌었나"를 추적하는 유일한 수단이다. */
    public String promptVersion() {
        return promptVersion;
    }

    public boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }
}

package com.isixs.paceon.api.aicomment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.aicomment.client.GmsClient;
import com.isixs.paceon.api.aicomment.client.GmsProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static com.isixs.paceon.api.aicomment.AiCommentFixtures.input;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class CommentGeneratorTest {

    private static final String CLEAN = """
            {
              "headline": "계획대로 잘 달렸어요",
              "sections": {
                "today": "오늘은 계획대로 마쳤어요.",
                "character": "후반이 조금 더 빨랐어요.",
                "vs_usual": "평소보다 빠르게 달렸어요.",
                "trend": "이번 주 첫 러닝이에요."
              },
              "suggestion_action": "오늘은 편한 강도로 20분 뛰어볼까요?"
            }
            """;

    /** 없는 숫자를 썼다. 해설 자체가 틀렸으므로 제안만 버려서는 살릴 수 없다. */
    private static final String HALLUCINATED_NUMBER = CLEAN.replace("후반이 조금 더 빨랐어요.", "평균 4:12/km 였어요.");

    /** 제안의 시간이 룰과 다르다. 해설은 멀쩡하므로 제안만 버리면 된다. */
    private static final String BAD_SUGGESTION = CLEAN.replace("20분", "35분");

    @Mock
    GmsClient gmsClient;

    private CommentGenerator generator;

    @BeforeEach
    void setUp() {
        GmsProperties properties = new GmsProperties(
                "https://gms.example/gmsapi", "key", "gpt-5.4-mini", 30, "v0.1");
        generator = new CommentGenerator(
                gmsClient, properties, new CommentResponseValidator(), new ObjectMapper());
    }

    @Test
    void acceptsACleanResponseWithoutRetrying() {
        given(gmsClient.complete(any(), any())).willReturn(CLEAN);

        CommentGenerationResult result = generator.generate(input("01-as-planned"));

        assertThat(result.succeeded()).isTrue();
        assertThat(result.attempts()).isEqualTo(1);
        assertThat(result.model()).isEqualTo("gpt-5.4-mini");
        assertThat(result.promptVersion()).isEqualTo("v0.1");
        verify(gmsClient, times(1)).complete(any(), any());
    }

    @Test
    void retriesOnceAndTellsTheModelWhatItBroke() {
        given(gmsClient.complete(any(), any())).willReturn(HALLUCINATED_NUMBER, CLEAN);

        CommentGenerationResult result = generator.generate(input("01-as-planned"));

        assertThat(result.succeeded()).isTrue();
        assertThat(result.attempts()).isEqualTo(2);

        ArgumentCaptor<List<GmsClient.ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(gmsClient, times(2)).complete(captor.capture(), any());
        List<GmsClient.ChatMessage> secondCall = captor.getAllValues().get(1);
        assertThat(secondCall).hasSize(4);
        assertThat(secondCall.get(3).content())
                .contains("직전 응답에 문제가 있습니다")
                .contains("4:12");
    }

    @Test
    void keepsTheCommentAndDropsOnlyTheSuggestionWhenTheSuggestionIsWrong() {
        given(gmsClient.complete(any(), any())).willReturn(BAD_SUGGESTION, BAD_SUGGESTION);

        CommentGenerationResult result = generator.generate(input("01-as-planned"));

        assertThat(result.succeeded()).isTrue();
        assertThat(result.output()).containsKey("sections");
        assertThat(result.output()).doesNotContainKeys("suggestion_reason", "suggestion_action");
    }

    @Test
    void failsWhenTheCommentItselfStaysBroken() {
        given(gmsClient.complete(any(), any())).willReturn(HALLUCINATED_NUMBER, HALLUCINATED_NUMBER);

        CommentGenerationResult result = generator.generate(input("01-as-planned"));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.output()).isNull();
        assertThat(result.violations()).isNotEmpty();
    }

    @Test
    void failsWhenTheResponseIsNotJson() {
        given(gmsClient.complete(any(), any())).willReturn("죄송합니다, 만들 수 없습니다.");

        CommentGenerationResult result = generator.generate(input("01-as-planned"));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.violations()).isNotEmpty();
    }

    @Test
    void sendsASchemaThatMatchesTheInput() {
        given(gmsClient.complete(any(), any())).willReturn(CLEAN);

        generator.generate(input("01-as-planned"));

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(gmsClient).complete(any(), captor.capture());
        assertThat(captor.getValue()).containsEntry("additionalProperties", false);
    }
}

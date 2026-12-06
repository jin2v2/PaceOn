package com.isixs.paceon.api.aicomment.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.isixs.paceon.api.aicomment.AiCommentFixtures.input;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 입력에 근거가 없는 칸은 스키마에서 빠져야 한다.
 *
 * <p>"빈 칸은 null 로 두세요"를 프롬프트로 부탁하면 모델이 어긴다. 칸이 없으면 채울 수가 없다.
 */
class CommentOutputSchemaTest {

    @Test
    void keepsEverySlotWhenTheInputIsComplete() {
        Map<String, Object> schema = CommentOutputSchema.of(input("01-as-planned"));

        assertThat(required(schema)).containsExactly("headline", "sections", "suggestion_action");
        assertThat(required(sections(schema))).containsExactly("today", "character", "vs_usual", "trend");
    }

    @Test
    void dropsComparisonAndTrendSlotsOnTheFirstRun() {
        Map<String, Object> schema = CommentOutputSchema.of(input("05-first-run"));

        assertThat(required(sections(schema))).containsExactly("today", "character");
    }

    @Test
    void dropsBothSuggestionSlotsWhenARetestIsDue() {
        Map<String, Object> schema = CommentOutputSchema.of(input("09-retest-due"));

        assertThat(required(schema)).containsExactly("headline", "sections");
    }

    @Test
    void keepsTheReasonSlotOnlyWhenTheRuleSuppliedReasonKeys() {
        assertThat(required(CommentOutputSchema.of(input("08-condition-high"))))
                .contains("suggestion_reason", "suggestion_action");
        assertThat(required(CommentOutputSchema.of(input("01-as-planned"))))
                .doesNotContain("suggestion_reason");
    }

    @SuppressWarnings("unchecked")
    private static List<String> required(Map<String, Object> schema) {
        return (List<String>) schema.get("required");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> sections(Map<String, Object> schema) {
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        return (Map<String, Object>) properties.get("sections");
    }
}

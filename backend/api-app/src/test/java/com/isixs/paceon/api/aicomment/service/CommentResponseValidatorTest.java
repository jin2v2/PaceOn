package com.isixs.paceon.api.aicomment.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.isixs.paceon.api.aicomment.AiCommentFixtures.input;
import static org.assertj.core.api.Assertions.assertThat;

class CommentResponseValidatorTest {

    private final CommentResponseValidator validator = new CommentResponseValidator();

    @Test
    void acceptsAResponseThatFollowsEveryRule() {
        Map<String, Object> output = output(
                "계획대로 잘 달렸어요",
                section("오늘은 계획대로 마쳤어요.", "후반이 조금 더 빨랐어요.", "평소보다 빠르게 달렸어요.", "이번 주 첫 러닝이에요."));
        output.put("suggestion_action", "오늘은 편한 강도로 20분 뛰어볼까요?");

        assertThat(validator.validate(input("01-as-planned"), output)).isEmpty();
    }

    @Test
    void rejectsComparisonTextWhenTheInputHasNoComparisonBlock() {
        Map<String, Object> output = output("좋았어요",
                section("오늘은 계획대로 마쳤어요.", "후반이 빨랐어요.", "평소보다 빨랐어요.", null));

        assertThat(validator.validate(input("05-first-run"), output))
                .anyMatch(violation -> violation.contains("vs_usual"));
    }

    @Test
    void rejectsASuggestionWhenTheInputHasNoNextSession() {
        Map<String, Object> output = output("좋았어요",
                section("오늘은 계획대로 마쳤어요.", "후반이 빨랐어요.", "평소보다 빨랐어요.", "이번 주 첫 러닝이에요."));
        output.put("suggestion_action", "오늘은 가볍게 뛰어볼까요?");

        assertThat(validator.validate(input("09-retest-due"), output))
                .anyMatch(violation -> violation.contains("next_session"));
    }

    @Test
    void rejectsAReasonClauseWhenTheInputCarriesNoReasonKeys() {
        Map<String, Object> output = output("좋았어요",
                section("오늘은 계획대로 마쳤어요.", "후반이 빨랐어요.", "평소보다 빨랐어요.", "이번 주 첫 러닝이에요."));
        output.put("suggestion_reason", "최근에 강한 러닝을 했으니");
        output.put("suggestion_action", "오늘은 편한 강도로 20분 뛰어볼까요?");

        assertThat(validator.validate(input("01-as-planned"), output))
                .anyMatch(violation -> violation.contains("reason_keys"));
    }

    @Test
    void rejectsANumberThatIsNotInTheInput() {
        Map<String, Object> output = output("좋았어요",
                section("평균 4:12/km 로 달렸어요.", "후반이 빨랐어요.", "평소보다 빨랐어요.", "이번 주 첫 러닝이에요."));
        output.put("suggestion_action", "오늘은 편한 강도로 20분 뛰어볼까요?");

        assertThat(validator.validate(input("01-as-planned"), output))
                .anyMatch(violation -> violation.contains("4:12"));
    }

    @Test
    void rejectsAnIntegerTruncatedFromDecimalInput() {
        Map<String, Object> response = output("오늘은 2km를 달렸어요.",
                section("달리기를 마쳤어요.", "꾸준히 달렸어요.", null, null));

        assertThat(validator.validate(Map.of("distance_km", 2.01), response))
                .anyMatch(violation -> violation.contains("\"2\""));
    }

    @Test
    void acceptsIntegerRenderingOfWholeNumberFloatingPointInputs() {
        Map<String, Object> response = output("2km",
                section("Completed 2km.", "Steady run.", null, null));

        assertThat(validator.validate(Map.of("distance_km", 2.0d), response)).isEmpty();
        assertThat(validator.validate(Map.of("distance_km", 2.0f), response)).isEmpty();
    }

    @Test
    void acceptsOneDecimalRoundingAndOriginalIntegerInput() {
        Map<String, Object> rounded = output("오늘은 2.0km를 달렸어요.",
                section("달리기를 마쳤어요.", "꾸준히 달렸어요.", null, null));
        Map<String, Object> originalInteger = output("오늘은 2km를 달렸어요.",
                section("달리기를 마쳤어요.", "꾸준히 달렸어요.", null, null));

        assertThat(validator.validate(Map.of("distance_km", 2.01), rounded)).isEmpty();
        assertThat(validator.validate(Map.of("distance_km", 2), originalInteger)).isEmpty();
    }

    @Test
    void rejectsInternalFieldNamesLeakingIntoTheText() {
        Map<String, Object> output = output("좋았어요",
                section("기록상 condition 이 높게 나왔어요.", "Z3 로 달렸어요.", "평소보다 빨랐어요.", "이번 주 첫 러닝이에요."));
        output.put("suggestion_action", "오늘은 편한 강도로 20분 뛰어볼까요?");

        assertThat(validator.validate(input("01-as-planned"), output))
                .anyMatch(violation -> violation.contains("condition"))
                .anyMatch(violation -> violation.contains("Z3"));
    }

    @Test
    void rejectsASuggestionWhoseMinutesDoNotMatchTheRule() {
        Map<String, Object> output = output("좋았어요",
                section("오늘은 계획대로 마쳤어요.", "후반이 빨랐어요.", "평소보다 빨랐어요.", "이번 주 첫 러닝이에요."));
        output.put("suggestion_action", "오늘은 편한 강도로 35분 뛰어볼까요?");

        assertThat(validator.validate(input("01-as-planned"), output))
                .anyMatch(violation -> violation.contains("minutes"));
    }

    @Test
    void rejectsALineBreakInsideASection() {
        Map<String, Object> output = output("좋았어요",
                section("오늘은 계획대로 마쳤어요.\n\n한 줄 더 썼어요.", "후반이 빨랐어요.", "평소보다 빨랐어요.", "이번 주 첫 러닝이에요."));
        output.put("suggestion_action", "오늘은 편한 강도로 20분 뛰어볼까요?");

        assertThat(validator.validate(input("01-as-planned"), output))
                .anyMatch(violation -> violation.contains("줄을 바꿨"));
    }

    // ---------------------------------------------------------------- 보조

    private static Map<String, Object> output(String headline, Map<String, Object> sections) {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("headline", headline);
        output.put("sections", sections);
        return output;
    }

    private static Map<String, Object> section(String today, String character, String vsUsual, String trend) {
        Map<String, Object> sections = new HashMap<>();
        sections.put("today", today);
        sections.put("character", character);
        sections.put("vs_usual", vsUsual);
        sections.put("trend", trend);
        return sections;
    }
}

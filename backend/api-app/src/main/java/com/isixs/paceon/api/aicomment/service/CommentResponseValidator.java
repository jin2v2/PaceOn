package com.isixs.paceon.api.aicomment.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LLM 응답이 규칙을 지켰는지 본다. 규격 ai-comment-io-spec.md §5.
 *
 * <p>프롬프트로 지시해도 지켜지지 않는 것들을 코드로 잡는다. 줄바꿈 금지, 빈 칸 처리,
 * 필드명 누수 세 가지가 실제로 프롬프트만으로는 안 됐다.
 *
 * <p>가장 중요한 것은 수치 대조다. 모델이 스플릿을 보고 평균을 직접 계산해 말하면
 * 그 숫자는 입력에 없으므로 걸린다. "계산하지 마라"를 부탁하는 대신 구조적으로 막는다.
 */
@Component
public class CommentResponseValidator {

    private static final Pattern NUMBER = Pattern.compile("\\d+:\\d{2}|\\d+(?:\\.\\d+)?");
    private static final Pattern MINUTES = Pattern.compile("(\\d+)\\s*분");

    /** 사용자 문장에 새면 안 되는 내부 필드 이름. 닫힌 집합이라 정규식으로 잡힌다. */
    private static final Pattern FIELD_NAME = Pattern.compile(
            "\\b(condition|verdict|caution|splits?|pace_summary|plan_vs_actual|pauses|meta"
                    + "|hr_drift_pct|run_count|reason_keys|next_session|vs_usual|trend|zone_label"
                    + "|minutes|in_range|completion_pct|distance_km|avg_hr|avg_pace|headline|sections)\\b"
                    + "|(?<![A-Za-z])Z[1-5](?![0-9])");

    private static final List<String> REQUIRED_SECTIONS = List.of("today", "character");

    /**
     * 위반 목록을 돌려준다. 비어 있으면 통과다.
     *
     * @param input  LLM 에 넘긴 입력. 어떤 블록이 있었는지 판단하는 기준이다
     * @param output 파싱한 응답
     */
    public List<String> validate(Map<String, Object> input, Map<String, Object> output) {
        return validate(input, output, true);
    }

    /**
     * @param includeSuggestion 제안 규칙까지 볼지. 제안을 떼어내고 해설만 살릴 수 있는지
     *                          판단할 때는 {@code false} 로 부른다. 그러지 않으면 떼어낸 것
     *                          자체를 "제안이 비었다"고 지적한다
     */
    public List<String> validate(Map<String, Object> input, Map<String, Object> output, boolean includeSuggestion) {
        List<String> violations = new ArrayList<>();
        if (output == null) {
            return List.of("응답이 비어 있습니다.");
        }

        Map<String, Object> sections = asMap(output.get("sections"));
        if (sections == null) {
            return List.of("sections 가 없거나 객체가 아닙니다.");
        }
        for (String key : REQUIRED_SECTIONS) {
            if (!sections.containsKey(key)) {
                violations.add("sections.%s 키가 없습니다.".formatted(key));
            }
        }
        if (!(output.get("headline") instanceof String headline) || headline.isBlank()) {
            violations.add("headline 이 비어 있습니다.");
        }

        checkAbsentBlock(input, sections, "vs_usual", violations);
        checkAbsentBlock(input, sections, "trend", violations);
        if (includeSuggestion) {
            checkSuggestion(input, output, violations);
        }
        checkLineBreaks(sections, violations);

        List<String> texts = texts(output);
        checkNumbers(input, texts, violations);
        checkFieldNames(texts, violations);
        return violations;
    }

    private void checkAbsentBlock(
            Map<String, Object> input,
            Map<String, Object> sections,
            String block,
            List<String> violations
    ) {
        if (!input.containsKey(block) && sections.get(block) != null) {
            violations.add(
                    "입력에 %s 블록이 없는데 sections.%s 에 값을 넣었습니다. 반드시 null 이어야 합니다."
                            .formatted(block, block));
        }
    }

    private void checkSuggestion(
            Map<String, Object> input,
            Map<String, Object> output,
            List<String> violations
    ) {
        Map<String, Object> nextSession = asMap(input.get("next_session"));
        String reason = asText(output.get("suggestion_reason"));
        String action = asText(output.get("suggestion_action"));

        if (nextSession == null) {
            if (reason != null || action != null) {
                violations.add("입력에 next_session 블록이 없는데 제안 문장을 썼습니다.");
            }
            return;
        }

        if (action == null || action.isBlank()) {
            violations.add("suggestion_action 이 비어 있습니다.");
        }
        if (nextSession.get("reason_keys") == null && reason != null) {
            violations.add("next_session 에 reason_keys 가 없는데 근거절을 썼습니다.");
        }

        Object minutes = nextSession.get("minutes");
        if (minutes != null) {
            String sentence = (reason == null ? "" : reason + " ") + (action == null ? "" : action);
            List<String> written = matches(MINUTES, sentence, 1);
            if (!written.isEmpty() && !written.contains(String.valueOf(minutes))) {
                violations.add("제안 문장의 시간이 next_session.minutes(%s)와 다릅니다.".formatted(minutes));
            }
        }
    }

    private void checkLineBreaks(Map<String, Object> sections, List<String> violations) {
        sections.forEach((key, value) -> {
            if (value instanceof String text && text.contains("\n")) {
                violations.add("sections.%s 안에서 줄을 바꿨습니다. 각 섹션은 한 문단이어야 합니다.".formatted(key));
            }
        });
    }

    private void checkNumbers(Map<String, Object> input, List<String> texts, List<String> violations) {
        Set<String> allowed = allowedNumbers(input);
        for (String text : texts) {
            for (String number : matches(NUMBER, text, 0)) {
                if (!allowed.contains(number)) {
                    violations.add("\"%s\" 는 입력에 없는 값입니다. 입력에 있는 숫자만 사용하세요."
                            .formatted(number));
                }
            }
        }
    }

    private void checkFieldNames(List<String> texts, List<String> violations) {
        Set<String> found = new LinkedHashSet<>();
        for (String text : texts) {
            Matcher matcher = FIELD_NAME.matcher(text);
            while (matcher.find()) {
                found.add(matcher.group());
            }
        }
        for (String name : found) {
            violations.add("\"%s\" 는 입력 데이터의 필드 이름입니다. 사람이 쓰는 말로 바꿔 주세요."
                    .formatted(name));
        }
    }

    // ---------------------------------------------------------------- 보조

    /** 입력에 등장하는 모든 숫자 표기. 반올림·부호를 뗀 형태도 허용한다. */
    private Set<String> allowedNumbers(Object node) {
        Set<String> found = new LinkedHashSet<>();
        collectNumbers(node, found);
        return found;
    }

    private void collectNumbers(Object node, Set<String> found) {
        if (node instanceof Map<?, ?> map) {
            map.values().forEach(value -> collectNumbers(value, found));
        } else if (node instanceof List<?> list) {
            list.forEach(value -> collectNumbers(value, found));
        } else if (node instanceof String text) {
            found.addAll(matches(NUMBER, text, 0));
        } else if (node instanceof Number number) {
            double value = Math.abs(number.doubleValue());
            found.add(number.toString());
            found.add(String.valueOf(value));
            found.add("%.1f".formatted(value));
            if (value == Math.rint(value)) {
                found.add(String.valueOf((long) value));
                found.add(String.valueOf((long) value) + ".0");
            }
        }
    }

    private List<String> texts(Map<String, Object> output) {
        List<String> texts = new ArrayList<>();
        addText(texts, output.get("headline"));
        Map<String, Object> sections = asMap(output.get("sections"));
        if (sections != null) {
            sections.values().forEach(value -> addText(texts, value));
        }
        addText(texts, output.get("suggestion_reason"));
        addText(texts, output.get("suggestion_action"));
        return texts;
    }

    private void addText(List<String> texts, Object value) {
        if (value instanceof String text && !text.isBlank()) {
            texts.add(text);
        }
    }

    private List<String> matches(Pattern pattern, String text, int group) {
        List<String> found = new ArrayList<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            found.add(matcher.group(group));
        }
        return found;
    }

    private String asText(Object value) {
        return value instanceof String text ? text : null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }
}

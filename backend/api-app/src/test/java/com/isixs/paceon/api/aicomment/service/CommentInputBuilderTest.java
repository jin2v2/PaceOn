package com.isixs.paceon.api.aicomment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.aicomment.config.AiCommentProperties;
import com.isixs.paceon.domain.aicomment.repository.RecentRunFact;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 파이썬 참조 구현({@code data/ai-comment-eval/build_samples.py})과 출력이 같은지 확인한다.
 *
 * <p>픽스처는 그 스크립트가 만든 것을 그대로 옮겨 왔다. {@code expected} 필드가 참조 구현의
 * 출력이고, 이 테스트는 자바 구현이 같은 JSON 을 만드는지 본다. 다시 만들려면
 * {@code python build_samples.py} 를 실행한 뒤 {@code fixtures/} 를 이 경로로 복사한다.
 */
class CommentInputBuilderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final CommentInputBuilder builder =
            new CommentInputBuilder(new AiCommentProperties(5, 3, 3, 30, 7));

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "01-as-planned",
            "02-too-fast",
            "03-incomplete",
            "04-free-run",
            "05-first-run",
            "06-second-run",
            "07-no-hr",
            "08-condition-high",
            "09-retest-due"
    })
    void matchesReferenceImplementation(String scenario) throws IOException {
        JsonNode fixture = load(scenario);

        Map<String, Object> actual = builder.build(context(fixture));

        // 직렬화한 뒤 다시 읽어 비교한다. valueToTree 는 long 을 LongNode 로 만들어
        // 값이 같아도 IntNode 와 다르다고 본다. 실제로 전송되는 것은 문자열이다.
        JsonNode produced = MAPPER.readTree(MAPPER.writeValueAsString(actual));
        assertThat(produced).isEqualTo(fixture.get("expected"));
    }

    @Test
    void omitsComparisonAndTrendOnTheFirstRun() throws IOException {
        Map<String, Object> input = builder.build(context(load("05-first-run")));

        assertThat(input).doesNotContainKeys("vs_usual", "trend");
    }

    @Test
    void omitsEveryHeartRateFieldWhenTheSensorDataIsMissing() throws IOException {
        Map<String, Object> input = builder.build(context(load("07-no-hr")));

        @SuppressWarnings("unchecked")
        Map<String, Object> today = (Map<String, Object>) input.get("today");
        assertThat(today).doesNotContainKeys("avg_hr", "condition", "hr_drift_pct");

        @SuppressWarnings("unchecked")
        Map<String, Object> vsUsual = (Map<String, Object>) input.get("vs_usual");
        assertThat(vsUsual).doesNotContainKeys("usual_hr", "hr_diff_bpm");
    }

    @Test
    void omitsThePlanComparisonOnAFreeRun() throws IOException {
        Map<String, Object> input = builder.build(context(load("04-free-run")));

        assertThat(input).doesNotContainKey("plan_vs_actual");

        @SuppressWarnings("unchecked")
        Map<String, Object> today = (Map<String, Object>) input.get("today");
        assertThat(today).doesNotContainKeys("verdict", "verdict_reasons");
    }

    @Test
    void omitsTheSuggestionWhenARetestIsDue() throws IOException {
        Map<String, Object> input = builder.build(context(load("09-retest-due")));

        assertThat(input).doesNotContainKey("next_session");
    }

    // ---------------------------------------------------------------- 픽스처

    private static JsonNode load(String scenario) throws IOException {
        String path = "/aicomment/fixtures/" + scenario + ".json";
        try (InputStream stream = CommentInputBuilderTest.class.getResourceAsStream(path)) {
            assertThat(stream).as("fixture %s", path).isNotNull();
            return MAPPER.readTree(stream);
        }
    }

    private static CommentInputContext context(JsonNode fixture) {
        JsonNode session = fixture.get("run_session");
        JsonNode result = fixture.get("run_result");

        List<RecentRunFact> recent = new ArrayList<>();
        for (JsonNode row : fixture.get("recent_runs")) {
            recent.add(new RecentRunFact(
                    new BigDecimal(row.get("distance_m").asText()),
                    row.get("avg_pace_sec_per_km").isNull() ? null : row.get("avg_pace_sec_per_km").asInt(),
                    row.get("avg_hr_bpm").isNull() ? null : (short) row.get("avg_hr_bpm").asInt(),
                    Instant.parse(session.get("ended_at").asText())
            ));
        }

        JsonNode days = fixture.get("days_since_last_run");
        return new CommentInputContext(
                MAPPER.convertValue(result.get("report_json"), Map.class),
                MAPPER.convertValue(fixture.get("runner_state").get("state_json"), Map.class),
                recent,
                fixture.get("run_count").asLong(),
                days == null || days.isNull() ? null : days.asInt(),
                LocalDate.parse(session.get("started_at").asText().substring(0, 10)),
                false
        );
    }
}

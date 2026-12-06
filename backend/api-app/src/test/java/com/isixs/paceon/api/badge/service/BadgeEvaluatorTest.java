package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.domain.badge.entity.Badge;
import com.isixs.paceon.domain.running.repository.BadgeRunFact;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BadgeEvaluatorTest {

    private final BadgeEvaluator evaluator = new BadgeEvaluator();

    @Test
    void evaluatesOnboardingAndDistanceCriteriaFromCompletedRunFacts() {
        List<BadgeRunFact> facts = List.of(
                run(1L, "4200.80", RunType.TEST_6MIN, null, "2026-09-01T00:00:00Z", "2026-09-01T00:10:00Z"),
                run(2L, "6000.70", RunType.DAILY, 31L, "2026-09-02T00:00:00Z", "2026-09-02T00:40:00Z")
        );
        BadgeEvaluationContext context = new BadgeEvaluationContext(facts, true);

        assertEvaluation("FIRST_RUN", Map.of("target_value", 1), context, 1, true);
        assertEvaluation("STATE_INITIALIZED", Map.of("target_value", 1), context, 1, true);
        assertEvaluation("FIRST_PRESCRIBED_RUN", Map.of("target_value", 1), context, 1, true);
        assertEvaluation("CUMULATIVE_DISTANCE", Map.of("target_value", 50_000), context, 10_201, false);
        assertEvaluation("SINGLE_RUN_DISTANCE", Map.of("target_value", 5_000), context, 5_000, true);
    }

    @Test
    void evaluatesLongestStreakAndFourConsecutiveHabitWeeksInSeoulTime() {
        List<BadgeRunFact> facts = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            facts.add(run(
                    (long) day,
                    "1000",
                    RunType.DAILY,
                    null,
                    "2026-06-%02dT21:00:00Z".formatted(day),
                    "2026-06-%02dT22:00:00Z".formatted(day)
            ));
        }
        long id = 100L;
        for (String date : List.of(
                "2026-07-06", "2026-07-08",
                "2026-07-13", "2026-07-15",
                "2026-07-20", "2026-07-22",
                "2026-07-27", "2026-07-29"
        )) {
            facts.add(run(
                    id++,
                    "1000",
                    RunType.DAILY,
                    null,
                    date + "T01:00:00Z",
                    date + "T02:00:00Z"
            ));
        }
        BadgeEvaluationContext context = new BadgeEvaluationContext(facts, false);

        assertEvaluation("STREAK_DAYS", Map.of("target_value", 7), context, 7, true);
        assertEvaluation(
                "HABIT_WEEKS",
                Map.of("target_value", 4, "minimum_runs_per_week", 2),
                context,
                4,
                true
        );
    }

    @Test
    void countsOnlyDailyRunsInsideConfiguredSeoulTimeWindow() {
        List<BadgeRunFact> facts = List.of(
                run(1L, "1000", RunType.DAILY, null, "2026-09-01T20:30:00Z", "2026-09-01T21:00:00Z"),
                run(2L, "1000", RunType.DAILY, null, "2026-09-02T21:30:00Z", "2026-09-02T22:00:00Z"),
                run(3L, "1000", RunType.DAILY, null, "2026-09-03T12:30:00Z", "2026-09-03T13:00:00Z"),
                run(4L, "1000", RunType.TEST_6MIN, null, "2026-09-04T20:30:00Z", "2026-09-04T21:00:00Z")
        );
        BadgeEvaluationContext context = new BadgeEvaluationContext(facts, false);

        assertEvaluation(
                "TIME_WINDOW_COUNT",
                Map.of("target_value", 5, "start_hour", 5, "end_hour", 7),
                context,
                2,
                false
        );
        assertEvaluation(
                "TIME_WINDOW_COUNT",
                Map.of("target_value", 5, "start_hour", 21, "end_hour", 24),
                context,
                1,
                false
        );
    }

    @Test
    void ignoresWeeklyCriteriaAndInvalidCatalogEntries() {
        BadgeEvaluationContext context = new BadgeEvaluationContext(List.of(), false);

        assertThat(evaluator.evaluate(badge("TIER_MILESTONE", Map.of("target_value", 2)), context)).isEmpty();
        assertThat(evaluator.evaluate(badge("WEEKLY_RANK_POSITION", Map.of("target_value", 1)), context)).isEmpty();
        assertThat(evaluator.evaluate(badge("STREAK_DAYS", Map.of()), context)).isEmpty();
    }

    private void assertEvaluation(
            String criteriaType,
            Map<String, Object> criteriaParams,
            BadgeEvaluationContext context,
            long expectedValue,
            boolean earned
    ) {
        BadgeEvaluation evaluation = evaluator.evaluate(badge(criteriaType, criteriaParams), context).orElseThrow();
        assertThat(evaluation.currentValue()).isEqualTo(expectedValue);
        assertThat(evaluation.earned()).isEqualTo(earned);
    }

    private Badge badge(String criteriaType, Map<String, Object> criteriaParams) {
        return Badge.create(
                criteriaType + "_BADGE",
                "TEST",
                "테스트 뱃지",
                "테스트 설명",
                criteriaType,
                criteriaParams
        );
    }

    private BadgeRunFact run(
            Long id,
            String distance,
            RunType type,
            Long prescriptionId,
            String startedAt,
            String endedAt
    ) {
        return new BadgeRunFact(
                id,
                new BigDecimal(distance),
                type,
                prescriptionId,
                Instant.parse(startedAt),
                Instant.parse(endedAt)
        );
    }
}

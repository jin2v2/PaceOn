package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.domain.badge.entity.Badge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Component
public class BadgeEvaluator {

    private static final Logger log = LoggerFactory.getLogger(BadgeEvaluator.class);

    Optional<BadgeEvaluation> evaluate(Badge badge, BadgeEvaluationContext context) {
        Long targetValue = longParameter(badge.getCriteriaParams(), "target_value", "targetValue");
        if (targetValue == null || targetValue < 1) {
            log.warn("Skipping badge with missing or invalid target_value: badgeCode={}", badge.getBadgeCode());
            return Optional.empty();
        }

        String criteriaType = badge.getCriteriaType().toUpperCase(Locale.ROOT);
        Long calculatedValue = switch (criteriaType) {
            case "FIRST_RUN", "RUN_COUNT" -> context.runCount();
            case "STATE_INITIALIZED" -> context.runnerStateInitialized();
            case "FIRST_PRESCRIBED_RUN", "PRESCRIBED_RUN_COUNT" -> context.prescribedDailyRunCount();
            case "CUMULATIVE_DISTANCE", "TOTAL_DISTANCE_M" -> context.cumulativeDistanceMeters();
            case "SINGLE_RUN_DISTANCE", "SINGLE_RUN_DISTANCE_M", "MAX_SINGLE_RUN_DISTANCE_M" ->
                    context.maximumSingleRunDistanceMeters();
            case "STREAK_DAYS" -> context.longestDailyRunStreak();
            case "HABIT_WEEKS" -> habitWeeks(badge, context);
            case "TIME_WINDOW_COUNT" -> timeWindowCount(badge, context);
            default -> null;
        };
        if (calculatedValue == null) {
            return Optional.empty();
        }
        return Optional.of(new BadgeEvaluation(Math.min(calculatedValue, targetValue), targetValue));
    }

    private Long habitWeeks(Badge badge, BadgeEvaluationContext context) {
        Long minimumRuns = longParameter(
                badge.getCriteriaParams(),
                "minimum_runs_per_week",
                "minimumRunsPerWeek"
        );
        if (minimumRuns == null || minimumRuns < 1 || minimumRuns > Integer.MAX_VALUE) {
            log.warn("Skipping HABIT_WEEKS badge with invalid minimum runs: badgeCode={}", badge.getBadgeCode());
            return null;
        }
        return context.longestHabitWeeks(minimumRuns.intValue());
    }

    private Long timeWindowCount(Badge badge, BadgeEvaluationContext context) {
        Long startHour = longParameter(badge.getCriteriaParams(), "start_hour", "startHour");
        Long endHour = longParameter(badge.getCriteriaParams(), "end_hour", "endHour");
        if (startHour == null || endHour == null
                || startHour < 0 || startHour > 23
                || endHour < 1 || endHour > 24
                || startHour >= endHour) {
            log.warn("Skipping TIME_WINDOW_COUNT badge with invalid hours: badgeCode={}", badge.getBadgeCode());
            return null;
        }
        return context.dailyRunsStartedWithin(startHour.intValue(), endHour.intValue());
    }

    private Long longParameter(Map<String, Object> parameters, String snakeCase, String camelCase) {
        Object value = parameters.containsKey(snakeCase)
                ? parameters.get(snakeCase)
                : parameters.get(camelCase);
        if (value instanceof Number number) {
            try {
                return new BigDecimal(number.toString()).longValueExact();
            } catch (ArithmeticException ignored) {
                return null;
            }
        }
        if (value instanceof String text) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}

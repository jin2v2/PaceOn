package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.domain.running.repository.BadgeRunFact;
import com.isixs.paceon.domain.running.type.RunType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BadgeEvaluationContext {

    private static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

    private final List<BadgeRunFact> allRuns;
    private final List<BadgeRunFact> dailyRuns;
    private final boolean runnerStateInitialized;

    BadgeEvaluationContext(List<BadgeRunFact> allRuns, boolean runnerStateInitialized) {
        this.allRuns = List.copyOf(allRuns);
        this.dailyRuns = allRuns.stream()
                .filter(run -> run.runType() == RunType.DAILY)
                .toList();
        this.runnerStateInitialized = runnerStateInitialized;
    }

    long runCount() {
        return allRuns.size();
    }

    long prescribedDailyRunCount() {
        return dailyRuns.stream()
                .filter(run -> run.prescriptionId() != null)
                .count();
    }

    long runnerStateInitialized() {
        return runnerStateInitialized ? 1L : 0L;
    }

    long cumulativeDistanceMeters() {
        BigDecimal distance = allRuns.stream()
                .map(BadgeRunFact::distanceM)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return wholeMeters(distance);
    }

    long maximumSingleRunDistanceMeters() {
        BigDecimal distance = allRuns.stream()
                .map(BadgeRunFact::distanceM)
                .max(BigDecimal::compareTo)
                .orElse(BigDecimal.ZERO);
        return wholeMeters(distance);
    }

    long longestDailyRunStreak() {
        List<LocalDate> dates = dailyRuns.stream()
                .filter(run -> run.endedAt() != null)
                .map(run -> run.endedAt().atZone(SERVICE_ZONE).toLocalDate())
                .distinct()
                .sorted()
                .toList();
        if (dates.isEmpty()) {
            return 0L;
        }

        long longest = 1L;
        long current = 1L;
        for (int index = 1; index < dates.size(); index++) {
            if (dates.get(index).equals(dates.get(index - 1).plusDays(1))) {
                current++;
                longest = Math.max(longest, current);
            } else {
                current = 1L;
            }
        }
        return longest;
    }

    long longestHabitWeeks(int minimumRunsPerWeek) {
        Map<LocalDate, Set<Long>> runsByWeek = new HashMap<>();
        for (BadgeRunFact run : dailyRuns) {
            if (run.endedAt() == null) {
                continue;
            }
            LocalDate weekStart = run.endedAt()
                    .atZone(SERVICE_ZONE)
                    .toLocalDate()
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            runsByWeek.computeIfAbsent(weekStart, ignored -> new HashSet<>())
                    .add(run.runSessionId());
        }

        List<LocalDate> satisfiedWeeks = new ArrayList<>();
        runsByWeek.forEach((week, runs) -> {
            if (runs.size() >= minimumRunsPerWeek) {
                satisfiedWeeks.add(week);
            }
        });
        satisfiedWeeks.sort(LocalDate::compareTo);
        if (satisfiedWeeks.isEmpty()) {
            return 0L;
        }

        long longest = 1L;
        long current = 1L;
        for (int index = 1; index < satisfiedWeeks.size(); index++) {
            if (satisfiedWeeks.get(index).equals(satisfiedWeeks.get(index - 1).plusWeeks(1))) {
                current++;
                longest = Math.max(longest, current);
            } else {
                current = 1L;
            }
        }
        return longest;
    }

    long dailyRunsStartedWithin(int startHour, int endHour) {
        return dailyRuns.stream()
                .filter(run -> run.startedAt() != null)
                .map(run -> run.startedAt().atZone(SERVICE_ZONE).getHour())
                .filter(hour -> hour >= startHour && hour < endHour)
                .count();
    }

    private long wholeMeters(BigDecimal distance) {
        return distance.setScale(0, RoundingMode.FLOOR).longValueExact();
    }
}

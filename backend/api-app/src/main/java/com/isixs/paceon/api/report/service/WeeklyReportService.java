package com.isixs.paceon.api.report.service;

import com.isixs.paceon.api.report.dto.WeeklyReportData;
import com.isixs.paceon.api.report.dto.WeeklyReportItem;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.WeeklyRunFact;
import com.isixs.paceon.domain.running.type.RunStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class WeeklyReportService {

    public static final int DEFAULT_WEEKS = 8;
    public static final int MAX_WEEKS = 12;
    public static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

    private final RunResultRepository runResultRepository;
    private final Clock clock;

    public WeeklyReportService(RunResultRepository runResultRepository, Clock clock) {
        this.runResultRepository = runResultRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public WeeklyReportData get(Integer userId, int weeks) {
        Objects.requireNonNull(userId);
        validateWeeks(weeks);

        LocalDate currentWeekStart = LocalDate.now(clock.withZone(SERVICE_ZONE))
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate firstWeekStart = currentWeekStart.minusWeeks(weeks - 1L);
        Instant fromInclusive = firstWeekStart.atStartOfDay(SERVICE_ZONE).toInstant();
        Instant toExclusive = currentWeekStart.plusWeeks(1).atStartOfDay(SERVICE_ZONE).toInstant();

        Map<LocalDate, WeeklyAccumulator> weekly = initializeWeeks(firstWeekStart, weeks);
        List<WeeklyRunFact> facts = runResultRepository.findWeeklyRunFacts(
                userId,
                RunStatus.COMPLETED,
                fromInclusive,
                toExclusive
        );
        for (WeeklyRunFact fact : facts) {
            LocalDate weekStart = fact.endedAt()
                    .atZone(SERVICE_ZONE)
                    .toLocalDate()
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            WeeklyAccumulator accumulator = weekly.get(weekStart);
            if (accumulator != null) {
                accumulator.add(fact);
            }
        }

        List<WeeklyReportItem> items = weekly.entrySet().stream()
                .map(entry -> entry.getValue().toItem(entry.getKey()))
                .toList();
        return new WeeklyReportData(SERVICE_ZONE.getId(), items);
    }

    private Map<LocalDate, WeeklyAccumulator> initializeWeeks(LocalDate firstWeekStart, int weeks) {
        Map<LocalDate, WeeklyAccumulator> weekly = new LinkedHashMap<>();
        for (int offset = 0; offset < weeks; offset++) {
            weekly.put(firstWeekStart.plusWeeks(offset), new WeeklyAccumulator());
        }
        return weekly;
    }

    private void validateWeeks(int weeks) {
        if (weeks < 1 || weeks > MAX_WEEKS) {
            throw RunApiException.invalidRequest("weeks는 1 이상 12 이하여야 합니다.");
        }
    }

    private static final class WeeklyAccumulator {

        private int runCount;
        private BigDecimal distanceM = BigDecimal.ZERO;
        private long durationS;
        private BigDecimal paceDistanceM = BigDecimal.ZERO;
        private long paceDurationS;

        private void add(WeeklyRunFact fact) {
            runCount = Math.addExact(runCount, 1);
            distanceM = distanceM.add(fact.distanceM());
            durationS = Math.addExact(durationS, fact.durationS().longValue());
            if (fact.averagePaceSecondsPerKm() != null && fact.distanceM().signum() > 0) {
                paceDistanceM = paceDistanceM.add(fact.distanceM());
                paceDurationS = Math.addExact(paceDurationS, fact.durationS().longValue());
            }
        }

        private WeeklyReportItem toItem(LocalDate weekStart) {
            return new WeeklyReportItem(
                    weekStart,
                    weekStart.plusDays(6),
                    runCount,
                    distanceM,
                    durationS,
                    averagePace()
            );
        }

        private Integer averagePace() {
            if (paceDistanceM.signum() == 0) {
                return null;
            }
            return BigDecimal.valueOf(paceDurationS)
                    .multiply(BigDecimal.valueOf(1_000))
                    .divide(paceDistanceM, 0, RoundingMode.HALF_UP)
                    .intValueExact();
        }
    }
}

package com.isixs.paceon.api.report.service;

import com.isixs.paceon.api.report.dto.WeeklyReportData;
import com.isixs.paceon.api.report.dto.WeeklyReportItem;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.WeeklyRunFact;
import com.isixs.paceon.domain.running.type.RunStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class WeeklyReportServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-19T03:00:00Z");
    private static final Instant FROM = Instant.parse("2026-08-30T15:00:00Z");
    private static final Instant TO = Instant.parse("2026-09-20T15:00:00Z");

    @Mock
    private RunResultRepository runResultRepository;

    private WeeklyReportService service;

    @BeforeEach
    void setUp() {
        service = new WeeklyReportService(
                runResultRepository,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void aggregatesByKoreanWeekFillsEmptyWeeksAndCalculatesWeightedPace() {
        given(runResultRepository.findWeeklyRunFacts(15, RunStatus.COMPLETED, FROM, TO))
                .willReturn(List.of(
                        fact("2026-08-30T15:00:00Z", "5000.00", 1_800),
                        fact("2026-09-06T14:59:59Z", "10000.00", 3_300),
                        fact("2026-09-13T15:00:00Z", "6200.00", 2_300)
                ));

        WeeklyReportData data = service.get(15, 3);

        assertThat(data.timezone()).isEqualTo("Asia/Seoul");
        assertThat(data.weeks()).hasSize(3);

        WeeklyReportItem first = data.weeks().get(0);
        assertThat(first.weekStart()).hasToString("2026-08-31");
        assertThat(first.weekEnd()).hasToString("2026-09-06");
        assertThat(first.runCount()).isEqualTo(2);
        assertThat(first.distanceM()).isEqualByComparingTo("15000.00");
        assertThat(first.durationS()).isEqualTo(5_100);
        assertThat(first.averagePaceSecondsPerKm()).isEqualTo(340);

        WeeklyReportItem empty = data.weeks().get(1);
        assertThat(empty.weekStart()).hasToString("2026-09-07");
        assertThat(empty.runCount()).isZero();
        assertThat(empty.distanceM()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(empty.durationS()).isZero();
        assertThat(empty.averagePaceSecondsPerKm()).isNull();

        WeeklyReportItem current = data.weeks().get(2);
        assertThat(current.weekStart()).hasToString("2026-09-14");
        assertThat(current.weekEnd()).hasToString("2026-09-20");
        assertThat(current.runCount()).isEqualTo(1);
        assertThat(current.averagePaceSecondsPerKm()).isEqualTo(371);
        verify(runResultRepository).findWeeklyRunFacts(15, RunStatus.COMPLETED, FROM, TO);
    }

    @Test
    void returnsNullPaceWhenWeeklyDistanceIsZero() {
        Instant from = Instant.parse("2026-09-13T15:00:00Z");
        given(runResultRepository.findWeeklyRunFacts(15, RunStatus.COMPLETED, from, TO))
                .willReturn(List.of(fact("2026-09-15T00:00:00Z", "0.00", 0)));

        WeeklyReportItem item = service.get(15, 1).weeks().get(0);

        assertThat(item.runCount()).isEqualTo(1);
        assertThat(item.distanceM()).isEqualByComparingTo("0.00");
        assertThat(item.averagePaceSecondsPerKm()).isNull();
    }

    @Test
    void doesNotInventWeeklyPaceWhenResultPaceWasUnavailable() {
        Instant from = Instant.parse("2026-09-13T15:00:00Z");
        given(runResultRepository.findWeeklyRunFacts(15, RunStatus.COMPLETED, from, TO))
                .willReturn(List.of(new WeeklyRunFact(
                        Instant.parse("2026-09-15T00:00:00Z"),
                        new BigDecimal("1000.00"),
                        360,
                        null
                )));

        WeeklyReportItem item = service.get(15, 1).weeks().get(0);

        assertThat(item.runCount()).isEqualTo(1);
        assertThat(item.distanceM()).isEqualByComparingTo("1000.00");
        assertThat(item.durationS()).isEqualTo(360);
        assertThat(item.averagePaceSecondsPerKm()).isNull();
    }

    @Test
    void calculatesWeeklyPaceFromRawDurationAndDistanceWithoutPerRunRoundingError() {
        Instant from = Instant.parse("2026-09-13T15:00:00Z");
        given(runResultRepository.findWeeklyRunFacts(15, RunStatus.COMPLETED, from, TO))
                .willReturn(List.of(
                        new WeeklyRunFact(
                                Instant.parse("2026-09-15T00:00:00Z"),
                                new BigDecimal("3000.00"),
                                1_000,
                                333
                        ),
                        new WeeklyRunFact(
                                Instant.parse("2026-09-16T00:00:00Z"),
                                new BigDecimal("13000.00"),
                                8_000,
                                615
                        )
                ));

        WeeklyReportItem item = service.get(15, 1).weeks().get(0);

        assertThat(item.averagePaceSecondsPerKm()).isEqualTo(563);
    }

    @Test
    void rejectsWeeksOutsideSwaggerRangeBeforeQuerying() {
        assertThatThrownBy(() -> service.get(15, 0))
                .isInstanceOf(RunApiException.class)
                .hasMessage("weeks는 1 이상 12 이하여야 합니다.");
        assertThatThrownBy(() -> service.get(15, 13))
                .isInstanceOf(RunApiException.class)
                .hasMessage("weeks는 1 이상 12 이하여야 합니다.");
        verifyNoInteractions(runResultRepository);
    }

    private WeeklyRunFact fact(String endedAt, String distanceM, int durationS) {
        BigDecimal distance = new BigDecimal(distanceM);
        Integer averagePace = distance.signum() > 0
                ? BigDecimal.valueOf(durationS)
                        .multiply(BigDecimal.valueOf(1_000))
                        .divide(distance, 0, java.math.RoundingMode.HALF_UP)
                        .intValueExact()
                : null;
        return new WeeklyRunFact(
                Instant.parse(endedAt),
                distance,
                durationS,
                averagePace
        );
    }
}

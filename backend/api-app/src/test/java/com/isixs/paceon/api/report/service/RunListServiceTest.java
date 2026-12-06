package com.isixs.paceon.api.report.service;

import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.report.dto.RunListData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.repository.RunListRow;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunListServiceTest {

    private static final Set<RunStatus> LISTED_STATUSES = Set.of(
            RunStatus.ENDED,
            RunStatus.PROCESSING,
            RunStatus.COMPLETED,
            RunStatus.FAILED
    );

    @Mock
    private RunSessionRepository runSessionRepository;

    private RunListCursorCodec cursorCodec;
    private RunListService service;

    @BeforeEach
    void setUp() {
        cursorCodec = new RunListCursorCodec();
        service = new RunListService(runSessionRepository, cursorCodec);
    }

    @Test
    void returnsEmptyFirstPageWithDefaultQuery() {
        given(runSessionRepository.findRunListRows(
                eq(15),
                eq(LISTED_STATUSES),
                eq(null),
                any(Pageable.class)
        )).willReturn(List.of());

        RunListData data = service.list(15, null, 20, null);

        assertThat(data.items()).isEmpty();
        assertThat(data.nextCursor()).isNull();
        verify(runSessionRepository).findRunListRows(
                eq(15),
                eq(LISTED_STATUSES),
                eq(null),
                org.mockito.ArgumentMatchers.argThat(pageable -> pageable.getPageSize() == 21)
        );
    }

    @Test
    void returnsNextCursorAndUsesItWithoutDuplicateBoundary() {
        RunListRow newest = row(3L, "2026-09-19T03:00:00Z", RunStatus.COMPLETED, true);
        RunListRow boundary = row(2L, "2026-09-19T02:00:00Z", RunStatus.COMPLETED, true);
        RunListRow extra = row(1L, "2026-09-19T01:00:00Z", RunStatus.COMPLETED, true);
        given(runSessionRepository.findRunListRows(
                eq(15), eq(LISTED_STATUSES), eq(null), any(Pageable.class)
        )).willReturn(List.of(newest, boundary, extra));

        RunListData firstPage = service.list(15, null, 2, null);

        assertThat(firstPage.items()).extracting(item -> item.runId())
                .containsExactly(newest.runId(), boundary.runId());
        assertThat(firstPage.nextCursor()).isNotBlank();

        RunListCursor decoded = cursorCodec.decode(firstPage.nextCursor());
        assertThat(decoded.startedAt()).isEqualTo(boundary.startedAt());
        assertThat(decoded.runSessionId()).isEqualTo(boundary.runSessionId());

        given(runSessionRepository.findRunListRowsBefore(
                eq(15),
                eq(LISTED_STATUSES),
                eq(null),
                eq(boundary.startedAt()),
                eq(boundary.runSessionId()),
                any(Pageable.class)
        )).willReturn(List.of(extra));

        RunListData secondPage = service.list(15, firstPage.nextCursor(), 2, null);

        assertThat(secondPage.items()).extracting(item -> item.runId())
                .containsExactly(extra.runId());
        assertThat(secondPage.nextCursor()).isNull();
    }

    @Test
    void mapsStatusesAndOnlyExposesReadyMetrics() {
        List<RunListRow> rows = List.of(
                row(5L, "2026-09-19T05:00:00Z", RunStatus.ENDED, false),
                row(4L, "2026-09-19T04:00:00Z", RunStatus.PROCESSING, false),
                row(3L, "2026-09-19T03:00:00Z", RunStatus.COMPLETED, true),
                row(2L, "2026-09-19T02:00:00Z", RunStatus.COMPLETED, false),
                row(1L, "2026-09-19T01:00:00Z", RunStatus.FAILED, false)
        );
        given(runSessionRepository.findRunListRows(
                eq(15), eq(LISTED_STATUSES), eq(RunType.DAILY), any(Pageable.class)
        )).willReturn(rows);

        RunListData data = service.list(15, null, 10, RunType.DAILY);

        assertThat(data.items()).extracting(item -> item.reportStatus())
                .containsExactly(
                        ReportStatus.PROCESSING,
                        ReportStatus.PROCESSING,
                        ReportStatus.READY,
                        ReportStatus.PROCESSING,
                        ReportStatus.FAILED
                );
        assertThat(data.items().get(2).distanceM()).isEqualByComparingTo("5000.00");
        assertThat(data.items().get(2).durationS()).isEqualTo(1_800);
        assertThat(data.items().get(0).distanceM()).isNull();
        assertThat(data.items().get(3).distanceM()).isNull();
        assertThat(data.items().get(4).distanceM()).isNull();
    }

    @Test
    void rejectsInvalidSizeAndCursorBeforeQueryingDatabase() {
        assertInvalidRequest(() -> service.list(15, null, 0, null));
        assertInvalidRequest(() -> service.list(15, null, 51, null));
        assertInvalidRequest(() -> service.list(15, "invalid***", 20, null));
        verifyNoInteractions(runSessionRepository);
    }

    private RunListRow row(long id, String startedAt, RunStatus status, boolean hasResult) {
        Instant start = Instant.parse(startedAt);
        return new RunListRow(
                id,
                UUID.randomUUID(),
                RunType.DAILY,
                status,
                start,
                start.plusSeconds(1_900),
                start.minusSeconds(10),
                hasResult ? id : null,
                hasResult ? new BigDecimal("5000.00") : null,
                hasResult ? 1_800 : null,
                hasResult ? 360 : null,
                hasResult ? (short) 150 : null
        );
    }

    private void assertInvalidRequest(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(RunApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST");
                });
    }
}

package com.isixs.paceon.api.report.service;

import com.isixs.paceon.api.report.dto.ReportStatus;
import com.isixs.paceon.api.report.dto.RunReportData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunReportServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private RunResultRepository runResultRepository;

    @Mock
    private RunSession session;

    @Mock
    private RunResult result;

    private RunReportService service;

    @BeforeEach
    void setUp() {
        service = new RunReportService(runSessionRepository, runResultRepository);
    }

    @ParameterizedTest
    @EnumSource(value = RunStatus.class, names = {"CREATED", "RUNNING", "PAUSED"})
    void returnsPendingBeforeRunEnds(RunStatus status) {
        UUID runId = givenOwnedRun(status);

        RunReportData data = service.get(15, runId);

        assertWithoutResult(data, ReportStatus.PENDING);
        verifyNoInteractions(runResultRepository);
    }

    @ParameterizedTest
    @EnumSource(value = RunStatus.class, names = {"ENDED", "PROCESSING"})
    void returnsProcessingWhileAnalysisIsPendingOrRunning(RunStatus status) {
        UUID runId = givenOwnedRun(status);

        RunReportData data = service.get(15, runId);

        assertWithoutResult(data, ReportStatus.PROCESSING);
        verifyNoInteractions(runResultRepository);
    }

    @Test
    void returnsReadyWithStoredResult() {
        UUID runId = givenOwnedRun(RunStatus.COMPLETED);
        Instant processedAt = Instant.parse("2026-09-19T07:30:00Z");
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("verdict", Map.of("label", "계획대로"));
        report.put("segments", List.of(Map.of("segment_no", 0)));
        report.put("condition", null);

        given(session.getId()).willReturn(9001L);
        given(runResultRepository.findById(9001L)).willReturn(Optional.of(result));
        given(result.getDistanceM()).willReturn(new BigDecimal("5125.40"));
        given(result.getElapsedS()).willReturn(1869);
        given(result.getDurationS()).willReturn(1799);
        given(result.getAveragePaceSecondsPerKm()).willReturn(351);
        given(result.getAverageHeartRateBpm()).willReturn((short) 162);
        given(result.getReportJson()).willReturn(report);
        given(result.getProcessedAt()).willReturn(processedAt);

        RunReportData data = service.get(15, runId);

        assertThat(data.reportStatus()).isEqualTo(ReportStatus.READY);
        assertThat(data.error()).isNull();
        assertThat(data.result().distanceM()).isEqualByComparingTo("5125.40");
        assertThat(data.result().elapsedS()).isEqualTo(1869);
        assertThat(data.result().durationS()).isEqualTo(1799);
        assertThat(data.result().averagePaceSecondsPerKm()).isEqualTo(351);
        assertThat(data.result().averageHeartRateBpm()).isEqualTo((short) 162);
        assertThat(data.result().report()).containsEntry("condition", null);
        assertThat(data.result().processedAt()).isEqualTo(processedAt);
        assertThatThrownBy(() -> data.result().report().put("extra", true))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void returnsProcessingWhenCompletedRunHasNoResultYet() {
        UUID runId = givenOwnedRun(RunStatus.COMPLETED);
        given(session.getId()).willReturn(9001L);
        given(runResultRepository.findById(9001L)).willReturn(Optional.empty());

        RunReportData data = service.get(15, runId);

        assertWithoutResult(data, ReportStatus.PROCESSING);
        verify(runResultRepository).findById(9001L);
    }

    @Test
    void returnsFailedWithRetryGuidance() {
        UUID runId = givenOwnedRun(RunStatus.FAILED);

        RunReportData data = service.get(15, runId);

        assertThat(data.reportStatus()).isEqualTo(ReportStatus.FAILED);
        assertThat(data.result()).isNull();
        assertThat(data.error().code()).isEqualTo("RUN_REPORT_FAILED");
        assertThat(data.error().message()).contains("다시 확인");
        verifyNoInteractions(runResultRepository);
    }

    @Test
    void returnsRunNotFoundWithoutRevealingOwnership() {
        UUID runId = UUID.randomUUID();
        given(runSessionRepository.findByRunUuidAndUserId(runId, 15))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(15, runId))
                .isInstanceOfSatisfying(RunApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(exception.getCode()).isEqualTo("RUN_NOT_FOUND");
                });
        verifyNoInteractions(runResultRepository);
    }

    @Test
    void rejectsMissingIdentifiersBeforeRepositoryLookup() {
        assertThatThrownBy(() -> service.get(null, UUID.randomUUID()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> service.get(15, null))
                .isInstanceOf(NullPointerException.class);
        verifyNoInteractions(runSessionRepository, runResultRepository);
    }

    private UUID givenOwnedRun(RunStatus status) {
        UUID runId = UUID.randomUUID();
        given(runSessionRepository.findByRunUuidAndUserId(runId, 15))
                .willReturn(Optional.of(session));
        given(session.getRunUuid()).willReturn(runId);
        given(session.getRunType()).willReturn(RunType.DAILY);
        given(session.getStatus()).willReturn(status);
        return runId;
    }

    private void assertWithoutResult(RunReportData data, ReportStatus status) {
        assertThat(data.reportStatus()).isEqualTo(status);
        assertThat(data.runType()).isEqualTo(RunType.DAILY);
        assertThat(data.result()).isNull();
        assertThat(data.error()).isNull();
    }
}

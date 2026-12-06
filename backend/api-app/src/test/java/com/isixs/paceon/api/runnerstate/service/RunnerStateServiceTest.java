package com.isixs.paceon.api.runnerstate.service;

import com.isixs.paceon.api.runnerstate.dto.RunnerStateData;
import com.isixs.paceon.api.runnerstate.dto.RunnerStateStatus;
import com.isixs.paceon.api.testrun.service.InitialTestReadiness;
import com.isixs.paceon.api.testrun.service.InitialTestReadinessService;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunnerStateServiceTest {

    @Mock
    private InitialTestReadinessService readinessService;

    @Mock
    private RunnerStateCurrent current;

    private RunnerStateService runnerStateService;

    @BeforeEach
    void setUp() {
        runnerStateService = new RunnerStateService(readinessService);
    }

    @Test
    void returnsNotReadyWhenInitialTestsAreNotReady() {
        given(readinessService.inspect(15)).willReturn(notReady(Optional.empty()));

        RunnerStateData result = runnerStateService.get(15);

        assertNotReady(result);
    }

    @Test
    void doesNotExposeStoredStateWhenLatestAnalysisIsNotReady() {
        given(readinessService.inspect(15)).willReturn(notReady(Optional.of(current)));

        RunnerStateData result = runnerStateService.get(15);

        assertNotReady(result);
    }

    @Test
    void returnsReadyStateAfterCommonReadinessCheckPasses() {
        Instant updatedAt = Instant.parse("2026-09-19T05:30:00Z");
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("initialization_status", "READY");
        state.put("tier", "beginner");
        state.put("confidence", "medium");
        state.put("zones", List.of(Map.of("zone", "Z1")));
        state.put("last_test_at", null);
        given(current.getStateJson()).willReturn(state);
        given(current.getUpdatedAt()).willReturn(updatedAt);
        given(readinessService.inspect(15)).willReturn(new InitialTestReadiness(
                Optional.empty(),
                Optional.of(current),
                true
        ));

        RunnerStateData result = runnerStateService.get(15);

        assertThat(result.status()).isEqualTo(RunnerStateStatus.READY);
        assertThat(result.state())
                .containsEntry("tier", "beginner")
                .containsEntry("confidence", "medium")
                .containsEntry("zones", List.of(Map.of("zone", "Z1")))
                .containsEntry("last_test_at", null);
        assertThat(result.nextAction()).isNull();
        assertThat(result.updatedAt()).isEqualTo(updatedAt);
        assertThatThrownBy(() -> result.state().put("tier", "advanced"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsMissingUserIdBeforeReadinessLookup() {
        assertThatThrownBy(() -> runnerStateService.get(null))
                .isInstanceOf(NullPointerException.class);
        verifyNoInteractions(readinessService);
    }

    private InitialTestReadiness notReady(Optional<RunnerStateCurrent> state) {
        return new InitialTestReadiness(Optional.empty(), state, false);
    }

    private void assertNotReady(RunnerStateData result) {
        assertThat(result.status()).isEqualTo(RunnerStateStatus.NOT_READY);
        assertThat(result.state()).isNull();
        assertThat(result.nextAction()).isNull();
        assertThat(result.updatedAt()).isNull();
    }
}

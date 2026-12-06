package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.api.badge.dto.NewBadgesData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.badge.repository.NewBadgeView;
import com.isixs.paceon.domain.badge.repository.UserBadgeRepository;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunBadgeServiceTest {

    @Mock
    private RunSessionRepository runSessionRepository;

    @Mock
    private UserBadgeRepository userBadgeRepository;

    private RunBadgeService runBadgeService;

    @BeforeEach
    void setUp() {
        runBadgeService = new RunBadgeService(runSessionRepository, userBadgeRepository);
    }

    @Test
    void returnsBadgesFirstEarnedByOwnedRun() {
        UUID runId = UUID.randomUUID();
        RunSession runSession = mock(RunSession.class);
        given(runSession.getId()).willReturn(91L);
        given(runSessionRepository.findByRunUuidAndUserId(runId, 15))
                .willReturn(Optional.of(runSession));
        NewBadgeView firstRun = badgeView(
                "FIRST_RUN",
                "첫걸음",
                "RUN",
                Instant.parse("2026-09-18T01:02:03Z")
        );
        NewBadgeView tenKilometers = badgeView(
                "DISTANCE_10K",
                "10km 달성",
                "DISTANCE",
                Instant.parse("2026-09-18T01:03:04Z")
        );
        given(userBadgeRepository.findEarnedByUserIdAndRunSessionId(15, 91L))
                .willReturn(List.of(firstRun, tenKilometers));

        NewBadgesData result = runBadgeService.listNewBadges(15, runId);

        assertThat(result.runId()).isEqualTo(runId);
        assertThat(result.badges()).hasSize(2);
        assertThat(result.badges().get(0).badgeCode()).isEqualTo("FIRST_RUN");
        assertThat(result.badges().get(0).name()).isEqualTo("첫걸음");
        assertThat(result.badges().get(0).earnedAt())
                .isEqualTo(Instant.parse("2026-09-18T01:02:03Z"));
        verify(userBadgeRepository).findEarnedByUserIdAndRunSessionId(15, 91L);
    }

    @Test
    void returnsEmptyBadgesWhenRunEarnedNone() {
        UUID runId = UUID.randomUUID();
        RunSession runSession = mock(RunSession.class);
        given(runSession.getId()).willReturn(91L);
        given(runSessionRepository.findByRunUuidAndUserId(runId, 15))
                .willReturn(Optional.of(runSession));
        given(userBadgeRepository.findEarnedByUserIdAndRunSessionId(15, 91L))
                .willReturn(List.of());

        NewBadgesData result = runBadgeService.listNewBadges(15, runId);

        assertThat(result.badges()).isEmpty();
    }

    @Test
    void rejectsMissingOrOtherUsersRunAsNotFound() {
        UUID runId = UUID.randomUUID();
        given(runSessionRepository.findByRunUuidAndUserId(runId, 15))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> runBadgeService.listNewBadges(15, runId))
                .isInstanceOfSatisfying(RunApiException.class, exception -> {
                    assertThat(exception.getStatus().value()).isEqualTo(404);
                    assertThat(exception.getCode()).isEqualTo("RUN_NOT_FOUND");
                });
        verifyNoInteractions(userBadgeRepository);
    }

    private NewBadgeView badgeView(
            String badgeCode,
            String name,
            String category,
            Instant earnedAt
    ) {
        NewBadgeView badge = mock(NewBadgeView.class);
        given(badge.getBadgeCode()).willReturn(badgeCode);
        given(badge.getName()).willReturn(name);
        given(badge.getCategory()).willReturn(category);
        given(badge.getEarnedAt()).willReturn(earnedAt);
        return badge;
    }
}

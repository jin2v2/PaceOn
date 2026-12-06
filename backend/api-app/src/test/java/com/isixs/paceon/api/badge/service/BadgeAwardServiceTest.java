package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.domain.badge.entity.Badge;
import com.isixs.paceon.domain.badge.entity.UserBadge;
import com.isixs.paceon.domain.badge.repository.BadgeRepository;
import com.isixs.paceon.domain.badge.repository.UserBadgeRepository;
import com.isixs.paceon.domain.runnerstate.repository.RunnerStateCurrentRepository;
import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.BadgeRunFact;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BadgeAwardServiceTest {

    private static final UUID RUN_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final Instant PROCESSED_AT = Instant.parse("2026-09-18T03:00:00Z");

    @Mock UserRepository userRepository;
    @Mock RunSessionRepository runSessionRepository;
    @Mock RunResultRepository runResultRepository;
    @Mock RunnerStateCurrentRepository runnerStateCurrentRepository;
    @Mock BadgeRepository badgeRepository;
    @Mock UserBadgeRepository userBadgeRepository;

    private BadgeAwardService service;

    @BeforeEach
    void setUp() {
        service = new BadgeAwardService(
                userRepository,
                runSessionRepository,
                runResultRepository,
                runnerStateCurrentRepository,
                badgeRepository,
                userBadgeRepository,
                new BadgeEvaluator()
        );
    }

    @Test
    void updatesProgressAndAwardsEveryThresholdCrossedByTheRun() {
        RunResult result = prepareCompletedRun();
        given(result.getProcessedAt()).willReturn(PROCESSED_AT);
        given(runnerStateCurrentRepository.existsById(15)).willReturn(true);
        given(userBadgeRepository.findByUserId(15)).willReturn(List.of());
        given(badgeRepository.findAllByOrderByCategoryAscBadgeCodeAsc()).willReturn(List.of(
                badge("FIRST_RUN", "FIRST_RUN", 1),
                badge("DISTANCE_10", "CUMULATIVE_DISTANCE", 10_000),
                badge("LONG_RUN_5K", "SINGLE_RUN_DISTANCE", 5_000),
                badge("LONG_RUN_10K", "SINGLE_RUN_DISTANCE", 10_000)
        ));

        BadgeAwardSummary summary = service.award(new BadgeAwardCommand(RUN_ID, 9001L, 15));

        assertThat(summary.evaluatedCount()).isEqualTo(4);
        assertThat(summary.newlyEarnedCount()).isEqualTo(3);
        ArgumentCaptor<List<UserBadge>> captor = listCaptor();
        verify(userBadgeRepository).saveAll(captor.capture());
        Map<String, UserBadge> saved = captor.getValue().stream()
                .collect(java.util.stream.Collectors.toMap(UserBadge::getBadgeCode, badge -> badge));

        assertThat(saved.get("FIRST_RUN").getEarnedAt()).isEqualTo(PROCESSED_AT);
        assertThat(saved.get("FIRST_RUN").getRunSessionId()).isEqualTo(9001L);
        assertThat(saved.get("DISTANCE_10").getCurrentValue()).isEqualTo(10_000L);
        assertThat(saved.get("LONG_RUN_5K").getCurrentValue()).isEqualTo(5_000L);
        assertThat(saved.get("LONG_RUN_10K").getCurrentValue()).isEqualTo(6_100L);
        assertThat(saved.get("LONG_RUN_10K").getEarnedAt()).isNull();
    }

    @Test
    void duplicateEvaluationNeverOverwritesFirstAwardAttribution() {
        prepareCompletedRun();
        Instant firstEarnedAt = Instant.parse("2026-08-01T01:00:00Z");
        UserBadge alreadyEarned = UserBadge.create(15, "FIRST_RUN", 7001L, 1L, firstEarnedAt);
        given(userBadgeRepository.findByUserId(15)).willReturn(List.of(alreadyEarned));
        given(badgeRepository.findAllByOrderByCategoryAscBadgeCodeAsc()).willReturn(List.of(
                badge("FIRST_RUN", "FIRST_RUN", 1)
        ));

        BadgeAwardSummary summary = service.award(new BadgeAwardCommand(RUN_ID, null, 15));

        assertThat(summary.newlyEarnedCount()).isZero();
        assertThat(alreadyEarned.getRunSessionId()).isEqualTo(7001L);
        assertThat(alreadyEarned.getEarnedAt()).isEqualTo(firstEarnedAt);
        verify(userBadgeRepository, never()).saveAll(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void updatesExistingUnearnedProgressWithoutCallingSaveAll() {
        RunResult result = prepareCompletedRun();
        given(result.getProcessedAt()).willReturn(PROCESSED_AT);
        UserBadge progress = UserBadge.create(15, "DISTANCE_10", null, 4_000L, null);
        given(userBadgeRepository.findByUserId(15)).willReturn(List.of(progress));
        given(badgeRepository.findAllByOrderByCategoryAscBadgeCodeAsc()).willReturn(List.of(
                badge("DISTANCE_10", "CUMULATIVE_DISTANCE", 10_000)
        ));

        BadgeAwardSummary summary = service.award(new BadgeAwardCommand(RUN_ID, null, 15));

        assertThat(summary.newlyEarnedCount()).isEqualTo(1);
        assertThat(progress.getCurrentValue()).isEqualTo(10_000L);
        assertThat(progress.getEarnedAt()).isEqualTo(PROCESSED_AT);
        verify(userBadgeRepository, never()).saveAll(org.mockito.ArgumentMatchers.anyList());
    }

    private RunResult prepareCompletedRun() {
        User user = mock(User.class);
        when(user.isActive()).thenReturn(true);
        RunSession session = mock(RunSession.class);
        when(session.getId()).thenReturn(9001L);
        when(session.getUserId()).thenReturn(15);
        when(session.getStatus()).thenReturn(RunStatus.COMPLETED);
        RunResult result = mock(RunResult.class);

        given(userRepository.findByIdForUpdate(15)).willReturn(Optional.of(user));
        given(runSessionRepository.findByRunUuid(RUN_ID)).willReturn(Optional.of(session));
        given(runResultRepository.findById(9001L)).willReturn(Optional.of(result));
        given(runResultRepository.findBadgeRunFacts(15, RunStatus.COMPLETED)).willReturn(List.of(
                new BadgeRunFact(
                        9001L,
                        new BigDecimal("6100.75"),
                        RunType.DAILY,
                        10L,
                        Instant.parse("2026-09-18T01:00:00Z"),
                        Instant.parse("2026-09-18T02:00:00Z")
                ),
                new BadgeRunFact(
                        8001L,
                        new BigDecimal("4200.75"),
                        RunType.TEST_6MIN,
                        null,
                        Instant.parse("2026-09-01T01:00:00Z"),
                        Instant.parse("2026-09-01T01:10:00Z")
                )
        ));
        return result;
    }

    private Badge badge(String code, String criteriaType, int targetValue) {
        return Badge.create(
                code,
                "TEST",
                code,
                "설명",
                criteriaType,
                Map.of("target_value", targetValue, "unit", "TEST")
        );
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ArgumentCaptor<List<UserBadge>> listCaptor() {
        return ArgumentCaptor.forClass((Class) List.class);
    }
}

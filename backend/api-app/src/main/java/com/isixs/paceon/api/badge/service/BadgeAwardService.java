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
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class BadgeAwardService {

    private final UserRepository userRepository;
    private final RunSessionRepository runSessionRepository;
    private final RunResultRepository runResultRepository;
    private final RunnerStateCurrentRepository runnerStateCurrentRepository;
    private final BadgeRepository badgeRepository;
    private final UserBadgeRepository userBadgeRepository;
    private final BadgeEvaluator badgeEvaluator;

    public BadgeAwardService(
            UserRepository userRepository,
            RunSessionRepository runSessionRepository,
            RunResultRepository runResultRepository,
            RunnerStateCurrentRepository runnerStateCurrentRepository,
            BadgeRepository badgeRepository,
            UserBadgeRepository userBadgeRepository,
            BadgeEvaluator badgeEvaluator
    ) {
        this.userRepository = userRepository;
        this.runSessionRepository = runSessionRepository;
        this.runResultRepository = runResultRepository;
        this.runnerStateCurrentRepository = runnerStateCurrentRepository;
        this.badgeRepository = badgeRepository;
        this.userBadgeRepository = userBadgeRepository;
        this.badgeEvaluator = badgeEvaluator;
    }

    @Transactional
    public BadgeAwardSummary award(BadgeAwardCommand command) {
        User user = userRepository.findByIdForUpdate(command.userId())
                .orElseThrow(() -> new BadgeAwardRejectedException("badge award user does not exist"));
        if (!user.isActive()) {
            throw new BadgeAwardRejectedException("badge award user is inactive");
        }

        RunSession runSession = runSessionRepository.findByRunUuid(command.runId())
                .orElseThrow(() -> new BadgeAwardNotReadyException("run session is not available yet"));
        validateRunSession(command, runSession);

        RunResult currentResult = runResultRepository.findById(runSession.getId())
                .orElseThrow(() -> new BadgeAwardNotReadyException("run result is not available yet"));
        List<BadgeRunFact> runFacts = runResultRepository.findBadgeRunFacts(
                command.userId(),
                RunStatus.COMPLETED
        );
        BadgeEvaluationContext context = new BadgeEvaluationContext(
                runFacts,
                runnerStateCurrentRepository.existsById(command.userId())
        );

        Map<String, UserBadge> progressByCode = userBadgeRepository.findByUserId(command.userId())
                .stream()
                .collect(Collectors.toMap(UserBadge::getBadgeCode, Function.identity()));
        List<UserBadge> newProgressRows = new ArrayList<>();
        int evaluated = 0;
        int newlyEarned = 0;

        for (Badge badge : badgeRepository.findAllByOrderByCategoryAscBadgeCodeAsc()) {
            UserBadge progress = progressByCode.get(badge.getBadgeCode());
            if (progress != null && progress.getEarnedAt() != null) {
                continue;
            }

            var evaluation = badgeEvaluator.evaluate(badge, context);
            if (evaluation.isEmpty()) {
                continue;
            }
            evaluated++;

            BadgeEvaluation value = evaluation.get();
            if (progress == null) {
                progress = UserBadge.create(
                        command.userId(),
                        badge.getBadgeCode(),
                        null,
                        value.currentValue(),
                        null
                );
                progressByCode.put(badge.getBadgeCode(), progress);
                newProgressRows.add(progress);
            }

            if (value.earned()) {
                boolean earned = progress.earn(
                        value.currentValue(),
                        runSession.getId(),
                        currentResult.getProcessedAt()
                );
                if (earned) {
                    newlyEarned++;
                }
            } else {
                progress.updateProgress(value.currentValue());
            }
        }

        if (!newProgressRows.isEmpty()) {
            userBadgeRepository.saveAll(newProgressRows);
        }
        return new BadgeAwardSummary(evaluated, newlyEarned);
    }

    private void validateRunSession(BadgeAwardCommand command, RunSession runSession) {
        if (!runSession.getUserId().equals(command.userId())) {
            throw new BadgeAwardRejectedException("event user does not own the run session");
        }
        if (command.runSessionId() != null && !runSession.getId().equals(command.runSessionId())) {
            throw new BadgeAwardRejectedException("event run_session_id does not match run_id");
        }
        if (runSession.getStatus() != RunStatus.COMPLETED) {
            throw new BadgeAwardNotReadyException("run session is not completed yet");
        }
    }
}

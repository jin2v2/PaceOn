package com.isixs.paceon.api.badge.service;

import com.isixs.paceon.api.badge.dto.NewBadgeItem;
import com.isixs.paceon.api.badge.dto.NewBadgesData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.badge.repository.NewBadgeView;
import com.isixs.paceon.domain.badge.repository.UserBadgeRepository;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class RunBadgeService {

    private final RunSessionRepository runSessionRepository;
    private final UserBadgeRepository userBadgeRepository;

    public RunBadgeService(
            RunSessionRepository runSessionRepository,
            UserBadgeRepository userBadgeRepository
    ) {
        this.runSessionRepository = runSessionRepository;
        this.userBadgeRepository = userBadgeRepository;
    }

    @Transactional(readOnly = true)
    public NewBadgesData listNewBadges(Integer userId, UUID runId) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);

        RunSession runSession = runSessionRepository
                .findByRunUuidAndUserId(runId, userId)
                .orElseThrow(RunApiException::runNotFound);

        return new NewBadgesData(
                runId,
                userBadgeRepository
                        .findEarnedByUserIdAndRunSessionId(userId, runSession.getId())
                        .stream()
                        .map(this::toItem)
                        .toList()
        );
    }

    private NewBadgeItem toItem(NewBadgeView badge) {
        return new NewBadgeItem(
                badge.getBadgeCode(),
                badge.getName(),
                badge.getCategory(),
                badge.getEarnedAt()
        );
    }
}

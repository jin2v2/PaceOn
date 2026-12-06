package com.isixs.paceon.api.aicomment.service;

import com.isixs.paceon.api.aicomment.config.AiCommentProperties;
import com.isixs.paceon.domain.aicomment.repository.AiCommentRunFactRepository;
import com.isixs.paceon.domain.aicomment.repository.RecentRunFact;
import com.isixs.paceon.domain.runnerstate.repository.RunnerStateCurrentRepository;
import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunStatus;
import com.isixs.paceon.domain.running.type.RunType;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * AI 코멘트 입력에 필요한 재료를 DB 에서 모은다. 읽기만 한다.
 *
 * <p>변환은 {@link CommentInputBuilder} 가 맡는다. 나눠야 변환을 DB 없이 테스트할 수 있다.
 */
@Service
public class CommentInputLoader {

    /** 주차·날짜 귀속 기준. 사용자별 시간대 정책은 아직 없다. */
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    private final RunSessionRepository runSessionRepository;
    private final RunResultRepository runResultRepository;
    private final RunnerStateCurrentRepository runnerStateCurrentRepository;
    private final AiCommentRunFactRepository runFactRepository;
    private final AiCommentProperties properties;

    public CommentInputLoader(
            RunSessionRepository runSessionRepository,
            RunResultRepository runResultRepository,
            RunnerStateCurrentRepository runnerStateCurrentRepository,
            AiCommentRunFactRepository runFactRepository,
            AiCommentProperties properties
    ) {
        this.runSessionRepository = runSessionRepository;
        this.runResultRepository = runResultRepository;
        this.runnerStateCurrentRepository = runnerStateCurrentRepository;
        this.runFactRepository = runFactRepository;
        this.properties = properties;
    }

    /**
     * 러닝 하나의 입력 재료를 모은다.
     *
     * <p>리포트나 러너 상태가 아직 없으면 비어 있는 값을 돌려준다. 이 경우 코멘트를 만들지 않는다.
     */
    @Transactional(readOnly = true)
    public Optional<CommentInputContext> load(Long runSessionId) {
        Optional<RunSession> session = runSessionRepository.findById(runSessionId);
        if (session.isEmpty()) {
            return Optional.empty();
        }
        Optional<RunResult> result = runResultRepository.findById(runSessionId);
        if (result.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(context(session.get(), result.get()));
    }

    private CommentInputContext context(RunSession session, RunResult result) {
        Integer userId = session.getUserId();
        Long sessionId = session.getId();

        Map<String, Object> stateJson = runnerStateCurrentRepository.findById(userId)
                .map(state -> state.getStateJson())
                .orElseGet(Map::of);

        List<RecentRunFact> recent = runFactRepository.findRecentFacts(
                userId,
                RunStatus.COMPLETED,
                RunType.DAILY,
                sessionId,
                PageRequest.of(0, properties.recentSampleSize())
        );

        long runCount = runFactRepository.countCompleted(userId, RunStatus.COMPLETED);

        Instant startedAt = session.getStartedAt();
        Integer daysSinceLastRun = startedAt == null ? null : runFactRepository
                .findPreviousEndedAt(userId, RunStatus.COMPLETED, sessionId, startedAt)
                .map(previous -> (int) Duration.between(previous, startedAt).toDays())
                .orElse(null);

        return new CommentInputContext(
                result.getReportJson(),
                stateJson,
                recent,
                runCount,
                daysSinceLastRun,
                (startedAt == null ? Instant.now() : startedAt).atZone(ZONE).toLocalDate(),
                session.getRunType() != null && session.getRunType().isTestRun()
        );
    }
}

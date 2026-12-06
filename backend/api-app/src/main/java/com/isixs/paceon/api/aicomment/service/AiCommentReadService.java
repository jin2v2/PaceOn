package com.isixs.paceon.api.aicomment.service;

import com.isixs.paceon.api.aicomment.config.AiCommentProperties;
import com.isixs.paceon.api.aicomment.dto.NextSuggestion;
import com.isixs.paceon.api.aicomment.dto.NextSuggestionData;
import com.isixs.paceon.api.aicomment.dto.RunCommentData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.aicomment.entity.UserNextSuggestion;
import com.isixs.paceon.domain.aicomment.repository.RunReportCommentRepository;
import com.isixs.paceon.domain.aicomment.repository.UserNextSuggestionRepository;
import com.isixs.paceon.domain.runnerstate.repository.RunnerStateCurrentRepository;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 앱이 AI 해설과 다음 세션 제안을 읽는다. */
@Service
public class AiCommentReadService {

    private static final Logger log = LoggerFactory.getLogger(AiCommentReadService.class);

    private static final Set<String> RETEST_FLAGS = Set.of("retest_due", "retest_overdue");

    private final RunSessionRepository runSessionRepository;
    private final RunReportCommentRepository commentRepository;
    private final UserNextSuggestionRepository suggestionRepository;
    private final RunnerStateCurrentRepository runnerStateCurrentRepository;
    private final AiCommentProperties properties;
    private final Clock clock;

    public AiCommentReadService(
            RunSessionRepository runSessionRepository,
            RunReportCommentRepository commentRepository,
            UserNextSuggestionRepository suggestionRepository,
            RunnerStateCurrentRepository runnerStateCurrentRepository,
            AiCommentProperties properties,
            Clock clock
    ) {
        this.runSessionRepository = runSessionRepository;
        this.commentRepository = commentRepository;
        this.suggestionRepository = suggestionRepository;
        this.runnerStateCurrentRepository = runnerStateCurrentRepository;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 러닝 하나의 해설.
     *
     * <p>아직 만들어지지 않았으면 {@code PENDING} 이다. 오류로 보지 않는다.
     */
    @Transactional(readOnly = true)
    public RunCommentData comment(Integer userId, UUID runId) {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(runId);

        RunSession session = runSessionRepository.findByRunUuidAndUserId(runId, userId)
                .orElseThrow(RunApiException::runNotFound);

        return commentRepository.findById(session.getId())
                .map(comment -> RunCommentData.from(runId, comment))
                .orElseGet(() -> RunCommentData.pending(runId));
    }

    /**
     * 다음 세션 제안.
     *
     * <p>제안은 러닝이 끝날 때 만들어 두고 다음 러닝을 시작할 때 읽는다. 그 사이 며칠이
     * 지날 수 있으므로 <b>읽는 시점에 다시 본다.</b>
     *
     * <ul>
     *   <li>오래된 제안은 버린다. "지난번에 ~했으니" 가 닷새 뒤에는 어색하다
     *   <li>그 사이 재테스트 시점이 됐으면 버린다. 제안 대신 테스트를 안내해야 한다
     * </ul>
     *
     * <p>버리면 앱이 기본값으로 설문을 띄운다.
     */
    @Transactional(readOnly = true)
    public NextSuggestionData nextSuggestion(Integer userId) {
        Objects.requireNonNull(userId);

        UserNextSuggestion suggestion = suggestionRepository.findById(userId).orElse(null);
        if (suggestion == null) {
            return NextSuggestionData.empty();
        }

        Duration age = Duration.between(suggestion.getGeneratedAt(), clock.instant());
        if (age.toDays() >= properties.suggestionMaxAgeDays()) {
            log.debug("오래된 제안이라 내보내지 않습니다. user_id={}, age_days={}", userId, age.toDays());
            return NextSuggestionData.empty();
        }
        if (retestDue(userId)) {
            log.debug("재테스트 시점이라 제안을 내보내지 않습니다. user_id={}", userId);
            return NextSuggestionData.empty();
        }

        return new NextSuggestionData(NextSuggestion.from(suggestion));
    }

    private boolean retestDue(Integer userId) {
        Map<String, Object> state = runnerStateCurrentRepository.findById(userId)
                .map(current -> current.getStateJson())
                .orElseGet(Map::of);

        if (state.get("flags") instanceof List<?> flags
                && flags.stream().anyMatch(flag -> flag instanceof String text && RETEST_FLAGS.contains(text))) {
            return true;
        }
        return state.get("days_to_test") instanceof Number days && days.intValue() <= 0;
    }
}

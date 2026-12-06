package com.isixs.paceon.api.aicomment.service;

import com.isixs.paceon.api.aicomment.client.GmsProperties;
import com.isixs.paceon.domain.aicomment.entity.RunReportComment;
import com.isixs.paceon.domain.aicomment.entity.UserNextSuggestion;
import com.isixs.paceon.domain.aicomment.repository.RunReportCommentRepository;
import com.isixs.paceon.domain.aicomment.repository.UserNextSuggestionRepository;
import com.isixs.paceon.domain.aicomment.type.AiCommentStatus;
import com.isixs.paceon.domain.running.entity.RunResult;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunResultRepository;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * 러닝 하나의 AI 코멘트를 만들어 저장한다.
 *
 * <p><b>트랜잭션을 걸지 않는다.</b> LLM 호출이 재시도까지 하면 1분 가까이 걸리는데, 그동안
 * DB 커넥션을 붙잡고 있으면 안 된다. 저장은 리포지토리 호출 단위로 각각 커밋한다.
 * 해설과 제안이 한 트랜잭션에 묶이지 않지만, 둘은 독립이고 최악이라도 제안이 한 세대
 * 뒤처질 뿐이다.
 */
@Service
public class AiCommentService {

    private static final Logger log = LoggerFactory.getLogger(AiCommentService.class);

    /** 이 횟수를 넘기면 더 시도하지 않는다. 계속 실패하며 크레딧을 태우는 것을 막는다. */
    private static final int MAX_ATTEMPTS = 3;

    private final RunSessionRepository runSessionRepository;
    private final RunResultRepository runResultRepository;
    private final RunReportCommentRepository commentRepository;
    private final UserNextSuggestionRepository suggestionRepository;
    private final CommentInputLoader inputLoader;
    private final CommentInputBuilder inputBuilder;
    private final CommentGenerator generator;
    private final GmsProperties gmsProperties;
    private final Clock clock;

    public AiCommentService(
            RunSessionRepository runSessionRepository,
            RunResultRepository runResultRepository,
            RunReportCommentRepository commentRepository,
            UserNextSuggestionRepository suggestionRepository,
            CommentInputLoader inputLoader,
            CommentInputBuilder inputBuilder,
            CommentGenerator generator,
            GmsProperties gmsProperties,
            Clock clock
    ) {
        this.runSessionRepository = runSessionRepository;
        this.runResultRepository = runResultRepository;
        this.commentRepository = commentRepository;
        this.suggestionRepository = suggestionRepository;
        this.inputLoader = inputLoader;
        this.inputBuilder = inputBuilder;
        this.generator = generator;
        this.gmsProperties = gmsProperties;
        this.clock = clock;
    }

    /** 이벤트에 내부 ID 가 없을 때 러닝 UUID 로 찾아 처리한다. */
    public void handleByRunUuid(java.util.UUID runUuid) {
        runSessionRepository.findByRunUuid(runUuid)
                .map(RunSession::getId)
                .ifPresentOrElse(
                        this::handle,
                        () -> log.warn("러닝 세션을 찾지 못했습니다. run_id={}", runUuid));
    }

    /**
     * 러닝 종료 이벤트 하나를 처리한다.
     *
     * <p>같은 이벤트를 두 번 받아도 한 번만 만든다. 리포트가 재처리되면 다시 만든다.
     */
    public void handle(Long runSessionId) {
        // 키가 없으면 아무것도 남기지 않고 넘어간다. 호출했다가 401 로 실패하면
        // FAILED 가 쌓여 시도 횟수를 다 태우고, 나중에 키를 넣어도 그 러닝은 영영 막힌다.
        if (!gmsProperties.configured()) {
            log.warn("GMS_API_KEY 가 없어 AI 코멘트를 만들지 않습니다. run_session_id={}", runSessionId);
            return;
        }

        Optional<RunResult> result = runResultRepository.findById(runSessionId);
        if (result.isEmpty()) {
            log.debug("리포트가 아직 없어 코멘트를 만들지 않습니다. run_session_id={}", runSessionId);
            return;
        }
        Optional<RunSession> session = runSessionRepository.findById(runSessionId);
        if (session.isEmpty()) {
            log.warn("러닝 세션을 찾지 못했습니다. run_session_id={}", runSessionId);
            return;
        }

        Instant now = clock.instant();
        RunReportComment comment = claim(runSessionId, result.get().getProcessedAt(), now);
        if (comment == null) {
            return;
        }

        Map<String, Object> input = inputLoader.load(runSessionId)
                .map(inputBuilder::build)
                .orElse(null);
        if (input == null) {
            log.warn("입력을 만들지 못했습니다. run_session_id={}", runSessionId);
            comment.markFailed("입력 조립 실패", null, null, clock.instant());
            commentRepository.save(comment);
            return;
        }

        CommentGenerationResult generated = generate(input);
        Instant finishedAt = clock.instant();

        if (generated.succeeded()) {
            comment.markReady(generated.output(), generated.model(), generated.promptVersion(), finishedAt);
            commentRepository.save(comment);
            saveSuggestion(session.get(), input, generated, finishedAt);
            log.info("AI 코멘트를 저장했습니다. run_session_id={}, attempts={}",
                    runSessionId, generated.attempts());
            return;
        }

        comment.markFailed(String.join(" / ", generated.violations()),
                generated.model(), generated.promptVersion(), finishedAt);
        commentRepository.save(comment);
        log.warn("AI 코멘트 생성에 실패했습니다. run_session_id={}, violations={}",
                runSessionId, generated.violations());
    }

    /**
     * 만들 차례인지 판단하고 {@code PENDING} 을 확보한다.
     *
     * @return 만들어야 하면 그 행, 건너뛰어야 하면 {@code null}
     */
    private RunReportComment claim(Long runSessionId, Instant sourceProcessedAt, Instant now) {
        RunReportComment existing = commentRepository.findById(runSessionId).orElse(null);
        if (existing == null) {
            return commentRepository.save(RunReportComment.pending(runSessionId, sourceProcessedAt, now));
        }
        if (!sourceProcessedAt.equals(existing.getSourceProcessedAt())) {
            // 리포트가 재처리됐다. 근거가 달라졌으므로 다시 만든다.
            existing.restart(sourceProcessedAt, now);
            return commentRepository.save(existing);
        }
        if (existing.getStatus() == AiCommentStatus.READY) {
            log.debug("이미 만들어진 코멘트가 있습니다. run_session_id={}", runSessionId);
            return null;
        }
        if (existing.getAttemptCount() >= MAX_ATTEMPTS) {
            log.debug("시도 횟수를 넘겨 더 만들지 않습니다. run_session_id={}, attempts={}",
                    runSessionId, existing.getAttemptCount());
            return null;
        }
        return existing;
    }

    private CommentGenerationResult generate(Map<String, Object> input) {
        try {
            return generator.generate(input);
        } catch (RuntimeException exception) {
            log.warn("LLM 호출에 실패했습니다.", exception);
            return new CommentGenerationResult(null, java.util.List.of(exception.getMessage()), 0, null, null);
        }
    }

    /** 제안이 만들어졌을 때만 저장한다. 없으면 앱이 기본값으로 설문을 띄운다. */
    private void saveSuggestion(
            RunSession session,
            Map<String, Object> input,
            CommentGenerationResult generated,
            Instant now
    ) {
        Map<String, Object> nextSession = asMap(input.get("next_session"));
        Object action = generated.output().get("suggestion_action");
        if (nextSession == null || !(action instanceof String actionText) || actionText.isBlank()) {
            return;
        }

        Integer userId = session.getUserId();
        UserNextSuggestion suggestion = suggestionRepository.findById(userId)
                .orElseGet(() -> UserNextSuggestion.of(userId));
        suggestion.update(
                String.valueOf(nextSession.get("zone_label")),
                ((Number) nextSession.get("minutes")).intValue(),
                asText(generated.output().get("suggestion_reason")),
                actionText,
                session.getId(),
                generated.model(),
                generated.promptVersion(),
                now
        );
        suggestionRepository.save(suggestion);
    }

    private static String asText(Object value) {
        return value instanceof String text ? text : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }
}

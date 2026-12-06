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
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.isixs.paceon.api.aicomment.AiCommentFixtures.input;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiCommentServiceTest {

    private static final Long SESSION_ID = 9001L;
    private static final Integer USER_ID = 42;
    private static final Instant PROCESSED_AT = Instant.parse("2026-10-05T08:30:00Z");
    private static final Instant NOW = Instant.parse("2026-10-05T08:31:00Z");

    private static final Map<String, Object> OUTPUT = Map.of(
            "headline", "계획대로 잘 달렸어요",
            "sections", Map.of("today", "오늘은 계획대로 마쳤어요.", "character", "후반이 빨랐어요."),
            "suggestion_action", "오늘은 편한 강도로 20분 뛰어볼까요?"
    );

    @Mock RunSessionRepository runSessionRepository;
    @Mock RunResultRepository runResultRepository;
    @Mock RunReportCommentRepository commentRepository;
    @Mock UserNextSuggestionRepository suggestionRepository;
    @Mock CommentInputLoader inputLoader;
    @Mock CommentInputBuilder inputBuilder;
    @Mock CommentGenerator generator;

    private AiCommentService service;

    @BeforeEach
    void setUp() {
        service = service(configured());

        given(runResultRepository.findById(SESSION_ID)).willReturn(Optional.of(runResult(PROCESSED_AT)));
        given(runSessionRepository.findById(SESSION_ID)).willReturn(Optional.of(runSession()));
        given(commentRepository.save(any())).willAnswer(call -> call.getArgument(0));
        given(inputLoader.load(SESSION_ID)).willReturn(Optional.of(context()));
        given(inputBuilder.build(any())).willReturn(input("01-as-planned"));
        given(generator.generate(any())).willReturn(success());
    }

    @Test
    void storesTheCommentAndTheSuggestionWhenGenerationSucceeds() {
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.empty());
        given(suggestionRepository.findById(USER_ID)).willReturn(Optional.empty());

        service.handle(SESSION_ID);

        ArgumentCaptor<RunReportComment> comment = ArgumentCaptor.forClass(RunReportComment.class);
        verify(commentRepository, org.mockito.Mockito.atLeastOnce()).save(comment.capture());
        RunReportComment saved = comment.getValue();
        assertThat(saved.getStatus()).isEqualTo(AiCommentStatus.READY);
        assertThat(saved.getCommentJson()).containsKey("sections");
        assertThat(saved.getSourceProcessedAt()).isEqualTo(PROCESSED_AT);

        ArgumentCaptor<UserNextSuggestion> suggestion = ArgumentCaptor.forClass(UserNextSuggestion.class);
        verify(suggestionRepository).save(suggestion.capture());
        assertThat(suggestion.getValue().getMinutes()).isEqualTo(20);
        assertThat(suggestion.getValue().getZoneLabel()).isEqualTo("편함");
        assertThat(suggestion.getValue().getAction()).contains("20분");
    }

    @Test
    void doesNotCallTheModelAgainForAnEventItAlreadyHandled() {
        RunReportComment existing = RunReportComment.pending(SESSION_ID, PROCESSED_AT, NOW);
        existing.markReady(OUTPUT, "gpt-5.4-mini", "v0.1", NOW);
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.of(existing));

        service.handle(SESSION_ID);

        verify(generator, never()).generate(any());
    }

    @Test
    void regeneratesWhenTheReportWasReprocessed() {
        RunReportComment existing = RunReportComment.pending(SESSION_ID, PROCESSED_AT.minusSeconds(600), NOW);
        existing.markReady(OUTPUT, "gpt-5.4-mini", "v0.1", NOW);
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.of(existing));
        given(suggestionRepository.findById(USER_ID)).willReturn(Optional.empty());

        service.handle(SESSION_ID);

        verify(generator).generate(any());
        assertThat(existing.getSourceProcessedAt()).isEqualTo(PROCESSED_AT);
    }

    @Test
    void stopsTryingAfterTooManyFailures() {
        RunReportComment existing = RunReportComment.pending(SESSION_ID, PROCESSED_AT, NOW);
        for (int i = 0; i < 3; i++) {
            existing.markFailed("실패", "gpt-5.4-mini", "v0.1", NOW);
        }
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.of(existing));

        service.handle(SESSION_ID);

        verify(generator, never()).generate(any());
    }

    @Test
    void recordsAFailureWithoutTouchingTheSuggestion() {
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.empty());
        given(generator.generate(any())).willReturn(new CommentGenerationResult(
                null, List.of("\"4:12\" 는 입력에 없는 값입니다."), 2, "gpt-5.4-mini", "v0.1"));

        service.handle(SESSION_ID);

        ArgumentCaptor<RunReportComment> comment = ArgumentCaptor.forClass(RunReportComment.class);
        verify(commentRepository, org.mockito.Mockito.atLeastOnce()).save(comment.capture());
        assertThat(comment.getValue().getStatus()).isEqualTo(AiCommentStatus.FAILED);
        assertThat(comment.getValue().getFailureReason()).contains("4:12");
        verify(suggestionRepository, never()).save(any());
    }

    @Test
    void skipsTheSuggestionWhenTheRuleDidNotProposeOne() {
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.empty());
        given(inputBuilder.build(any())).willReturn(input("09-retest-due"));

        service.handle(SESSION_ID);

        verify(suggestionRepository, never()).save(any());
    }

    @Test
    void doesNothingWhenTheReportIsNotReadyYet() {
        given(runResultRepository.findById(SESSION_ID)).willReturn(Optional.empty());

        service.handle(SESSION_ID);

        verify(commentRepository, never()).save(any());
        verify(generator, never()).generate(any());
    }

    @Test
    void survivesAModelCallThatThrows() {
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.empty());
        given(generator.generate(any())).willThrow(new IllegalStateException("타임아웃"));

        service.handle(SESSION_ID);

        ArgumentCaptor<RunReportComment> comment = ArgumentCaptor.forClass(RunReportComment.class);
        verify(commentRepository, org.mockito.Mockito.atLeastOnce()).save(comment.capture());
        assertThat(comment.getValue().getStatus()).isEqualTo(AiCommentStatus.FAILED);
    }

    @Test
    void leavesNoTraceWhenTheApiKeyIsMissing() {
        service = service(new GmsProperties("https://gms.example/gmsapi", "", "gpt-5.4-mini", 30, "v0.1"));

        service.handle(SESSION_ID);

        verify(commentRepository, never()).save(any());
        verify(generator, never()).generate(any());
    }

    // ---------------------------------------------------------------- 보조

    private AiCommentService service(GmsProperties properties) {
        return new AiCommentService(
                runSessionRepository, runResultRepository, commentRepository, suggestionRepository,
                inputLoader, inputBuilder, generator, properties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private GmsProperties configured() {
        return new GmsProperties("https://gms.example/gmsapi", "key", "gpt-5.4-mini", 30, "v0.1");
    }

    private CommentGenerationResult success() {
        return new CommentGenerationResult(OUTPUT, List.of(), 1, "gpt-5.4-mini", "v0.1");
    }

    private CommentInputContext context() {
        return new CommentInputContext(
                Map.of(), Map.of(), List.of(), 12L, 3,
                java.time.LocalDate.of(2026, 10, 5), false);
    }

    private RunResult runResult(Instant processedAt) {
        return RunResult.create(
                SESSION_ID, new BigDecimal("5180.00"), 1_800, 1_800, 347, (short) 162,
                Map.of("summary", Map.of()), processedAt);
    }

    private RunSession runSession() {
        RunSession session = RunSession.create(
                USER_ID, null, UUID.randomUUID(), RunType.DAILY, NOW.minusSeconds(3_600));
        ReflectionTestUtils.setField(session, "id", SESSION_ID);
        return session;
    }
}

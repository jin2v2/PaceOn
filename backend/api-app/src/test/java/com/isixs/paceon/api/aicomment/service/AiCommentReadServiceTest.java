package com.isixs.paceon.api.aicomment.service;

import com.isixs.paceon.api.aicomment.config.AiCommentProperties;
import com.isixs.paceon.api.aicomment.dto.NextSuggestionData;
import com.isixs.paceon.api.aicomment.dto.RunCommentData;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.aicomment.entity.RunReportComment;
import com.isixs.paceon.domain.aicomment.entity.UserNextSuggestion;
import com.isixs.paceon.domain.aicomment.repository.RunReportCommentRepository;
import com.isixs.paceon.domain.aicomment.repository.UserNextSuggestionRepository;
import com.isixs.paceon.domain.aicomment.type.AiCommentStatus;
import com.isixs.paceon.domain.runnerstate.entity.RunnerStateCurrent;
import com.isixs.paceon.domain.runnerstate.repository.RunnerStateCurrentRepository;
import com.isixs.paceon.domain.running.entity.RunSession;
import com.isixs.paceon.domain.running.repository.RunSessionRepository;
import com.isixs.paceon.domain.running.type.RunType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiCommentReadServiceTest {

    private static final Integer USER_ID = 42;
    private static final Long SESSION_ID = 9001L;
    private static final UUID RUN_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final Instant NOW = Instant.parse("2026-10-10T09:00:00Z");

    @Mock RunSessionRepository runSessionRepository;
    @Mock RunReportCommentRepository commentRepository;
    @Mock UserNextSuggestionRepository suggestionRepository;
    @Mock RunnerStateCurrentRepository runnerStateCurrentRepository;

    private AiCommentReadService service;

    @BeforeEach
    void setUp() {
        service = new AiCommentReadService(
                runSessionRepository, commentRepository, suggestionRepository,
                runnerStateCurrentRepository,
                new AiCommentProperties(5, 3, 3, 30, 7),
                Clock.fixed(NOW, ZoneOffset.UTC));

        given(runSessionRepository.findByRunUuidAndUserId(RUN_ID, USER_ID))
                .willReturn(Optional.of(runSession()));
        given(runnerStateCurrentRepository.findById(USER_ID)).willReturn(Optional.empty());
    }

    // ---------------------------------------------------------------- 해설

    @Test
    void reportsPendingWhenTheCommentHasNotBeenMadeYet() {
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.empty());

        RunCommentData data = service.comment(USER_ID, RUN_ID);

        assertThat(data.commentStatus()).isEqualTo(AiCommentStatus.PENDING);
        assertThat(data.commentJson()).isNull();
    }

    @Test
    void returnsTheCommentOnceItIsReady() {
        RunReportComment comment = RunReportComment.pending(SESSION_ID, NOW, NOW);
        comment.markReady(Map.of("headline", "잘 달렸어요"), "gpt-5.4-mini", "v0.1", NOW);
        given(commentRepository.findById(SESSION_ID)).willReturn(Optional.of(comment));

        RunCommentData data = service.comment(USER_ID, RUN_ID);

        assertThat(data.commentStatus()).isEqualTo(AiCommentStatus.READY);
        assertThat(data.commentJson()).containsEntry("headline", "잘 달렸어요");
    }

    @Test
    void refusesARunThatBelongsToSomeoneElse() {
        given(runSessionRepository.findByRunUuidAndUserId(RUN_ID, USER_ID)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.comment(USER_ID, RUN_ID))
                .isInstanceOf(RunApiException.class);
    }

    // ---------------------------------------------------------------- 제안

    @Test
    void returnsNothingWhenNoSuggestionWasStored() {
        given(suggestionRepository.findById(USER_ID)).willReturn(Optional.empty());

        assertThat(service.nextSuggestion(USER_ID).nextSuggestion()).isNull();
    }

    @Test
    void returnsAFreshSuggestion() {
        given(suggestionRepository.findById(USER_ID))
                .willReturn(Optional.of(suggestion(NOW.minusSeconds(2 * 86_400))));

        NextSuggestionData data = service.nextSuggestion(USER_ID);

        assertThat(data.nextSuggestion()).isNotNull();
        assertThat(data.nextSuggestion().minutes()).isEqualTo(30);
        assertThat(data.nextSuggestion().zoneLabel()).isEqualTo("편함");
    }

    @Test
    void dropsASuggestionThatSatTooLong() {
        given(suggestionRepository.findById(USER_ID))
                .willReturn(Optional.of(suggestion(NOW.minusSeconds(8 * 86_400))));

        assertThat(service.nextSuggestion(USER_ID).nextSuggestion()).isNull();
    }

    @Test
    void dropsTheSuggestionOnceARetestBecameDue() {
        RunnerStateCurrent state = runnerState(Map.of("flags", List.of("retest_overdue")));
        given(suggestionRepository.findById(USER_ID))
                .willReturn(Optional.of(suggestion(NOW.minusSeconds(86_400))));
        given(runnerStateCurrentRepository.findById(USER_ID)).willReturn(Optional.of(state));

        assertThat(service.nextSuggestion(USER_ID).nextSuggestion()).isNull();
    }

    @Test
    void dropsTheSuggestionWhenTheTestCountdownRanOut() {
        RunnerStateCurrent state = runnerState(Map.of("flags", List.of(), "days_to_test", 0));
        given(suggestionRepository.findById(USER_ID))
                .willReturn(Optional.of(suggestion(NOW.minusSeconds(86_400))));
        given(runnerStateCurrentRepository.findById(USER_ID)).willReturn(Optional.of(state));

        assertThat(service.nextSuggestion(USER_ID).nextSuggestion()).isNull();
    }

    // ---------------------------------------------------------------- 보조

    private RunSession runSession() {
        RunSession session = RunSession.create(USER_ID, null, RUN_ID, RunType.DAILY, NOW.minusSeconds(7_200));
        ReflectionTestUtils.setField(session, "id", SESSION_ID);
        return session;
    }

    private UserNextSuggestion suggestion(Instant generatedAt) {
        UserNextSuggestion suggestion = UserNextSuggestion.of(USER_ID);
        suggestion.update("편함", 30, "최근에 강한 러닝을 했으니",
                "오늘은 편한 강도로 30분만 뛰어볼까요?", SESSION_ID, "gpt-5.4-mini", "v0.1", generatedAt);
        return suggestion;
    }

    /** 생성자가 protected 라 목으로 만든다. 읽는 값은 state_json 하나뿐이다. */
    private RunnerStateCurrent runnerState(Map<String, Object> stateJson) {
        RunnerStateCurrent state = org.mockito.Mockito.mock(RunnerStateCurrent.class);
        given(state.getStateJson()).willReturn(stateJson);
        return state;
    }
}

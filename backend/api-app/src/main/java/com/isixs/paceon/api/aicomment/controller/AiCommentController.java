package com.isixs.paceon.api.aicomment.controller;

import com.isixs.paceon.api.aicomment.dto.NextSuggestionResponseEnvelope;
import com.isixs.paceon.api.aicomment.dto.RunCommentResponseEnvelope;
import com.isixs.paceon.api.aicomment.service.AiCommentReadService;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * AI 해설과 다음 세션 제안 조회.
 *
 * <p>기존 리포트 조회({@code /api/runs/{run_id}/report})와 별도 경로다. 해설 생성이
 * 실패해도 리포트 조회는 영향을 받지 않아야 하므로 응답을 섞지 않는다.
 */
@RestController
public class AiCommentController {

    private final AiCommentReadService aiCommentReadService;
    private final CurrentUserProvider currentUserProvider;

    public AiCommentController(
            AiCommentReadService aiCommentReadService,
            CurrentUserProvider currentUserProvider
    ) {
        this.aiCommentReadService = aiCommentReadService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping("/api/runs/{run_id}/comment")
    public ResponseEntity<RunCommentResponseEnvelope> comment(@PathVariable("run_id") UUID runId) {
        Integer userId = currentUserProvider.currentUserId();
        return ResponseEntity.ok(
                new RunCommentResponseEnvelope(aiCommentReadService.comment(userId, runId)));
    }

    /**
     * 러닝 시작 화면이 읽는다. 이미 만들어져 있어 지연이 없다.
     *
     * <p>{@code /api/runs/{run_id}} 아래에 두지 않는다. 경로 변수가 UUID 라 고정 문자열과
     * 부딪힌다.
     */
    @GetMapping("/api/suggestions/next")
    public ResponseEntity<NextSuggestionResponseEnvelope> nextSuggestion() {
        Integer userId = currentUserProvider.currentUserId();
        return ResponseEntity.ok(
                new NextSuggestionResponseEnvelope(aiCommentReadService.nextSuggestion(userId)));
    }
}

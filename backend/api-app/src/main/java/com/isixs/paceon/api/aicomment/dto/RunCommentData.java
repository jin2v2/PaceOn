package com.isixs.paceon.api.aicomment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.isixs.paceon.domain.aicomment.entity.RunReportComment;
import com.isixs.paceon.domain.aicomment.type.AiCommentStatus;

import java.util.Map;
import java.util.UUID;

/**
 * 러닝 하나의 AI 해설.
 *
 * <p>아직 만들어지지 않은 러닝을 조회해도 오류가 아니다. {@code PENDING} 으로 응답하고
 * 앱은 스켈레톤을 그린다. 리포트 조회와 독립이라 해설이 없어도 리포트는 정상 표시된다.
 */
public record RunCommentData(
        @JsonProperty("run_id")
        UUID runId,

        @JsonProperty("comment_status")
        AiCommentStatus commentStatus,

        @JsonProperty("comment_json")
        Map<String, Object> commentJson
) {

    public static RunCommentData pending(UUID runId) {
        return new RunCommentData(runId, AiCommentStatus.PENDING, null);
    }

    public static RunCommentData from(UUID runId, RunReportComment comment) {
        return new RunCommentData(runId, comment.getStatus(), comment.getCommentJson());
    }
}

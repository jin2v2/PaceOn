package com.isixs.paceon.api.aicomment.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * {@code run.report.ready} 에서 코멘트 생성에 필요한 것만 읽는다.
 *
 * <p>같은 토픽을 뱃지 소비자도 읽는다. 계약은 공유하지만 코드는 나눠 둔다. 한쪽 기능의
 * 사정으로 다른 쪽이 바뀌지 않게 하려는 것이다.
 *
 * @param runId        파티션 키와 같아야 하는 러닝 UUID
 * @param runSessionId 백엔드 내부 ID. 없을 수 있어 그때는 UUID 로 찾는다
 * @param reportStatus {@code READY} 가 아니면 만들지 않는다
 */
public record AiCommentTriggerEvent(UUID runId, Long runSessionId, String reportStatus) {

    public static AiCommentTriggerEvent decode(ObjectMapper objectMapper, String key, String payload) {
        if (payload == null || payload.isBlank()) {
            throw new InvalidAiCommentTriggerException("payload 가 비어 있습니다.");
        }
        try {
            JsonNode root = objectMapper.readTree(payload);
            JsonNode runIdNode = root.get("run_id");
            if (runIdNode == null || !runIdNode.isTextual()) {
                throw new InvalidAiCommentTriggerException("run_id 가 없습니다.");
            }
            UUID runId = UUID.fromString(runIdNode.asText());
            if (key == null || !runId.toString().equals(key)) {
                throw new InvalidAiCommentTriggerException("Kafka key 가 run_id 와 다릅니다.");
            }

            JsonNode sessionNode = root.get("run_session_id");
            Long runSessionId = sessionNode != null && sessionNode.canConvertToLong() && sessionNode.asLong() > 0
                    ? sessionNode.asLong()
                    : null;

            JsonNode statusNode = root.get("report_status");
            String reportStatus = statusNode != null && statusNode.isTextual() ? statusNode.asText() : null;

            return new AiCommentTriggerEvent(runId, runSessionId, reportStatus);
        } catch (InvalidAiCommentTriggerException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new InvalidAiCommentTriggerException("payload 를 읽지 못했습니다.", exception);
        }
    }

    /** 상태가 없으면 준비된 것으로 본다. 뱃지 소비자와 같은 해석이다. */
    public boolean ready() {
        return reportStatus == null || "READY".equals(reportStatus);
    }
}

package com.isixs.paceon.api.aicomment.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.aicomment.service.AiCommentService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 러닝 리포트가 확정되면 AI 코멘트를 만든다.
 *
 * <p>기존 {@code run.report.ready} 토픽에 컨슈머 그룹만 하나 더 붙인다. 토픽·페이로드와
 * 뱃지 소비자는 건드리지 않는다. 토픽과 그룹은 환경변수로 읽어 {@code application.yml} 도
 * 그대로 둔다.
 *
 * <p><b>예외를 밖으로 던지지 않는다.</b> 이 소비자에는 DLT 설정이 없어서 던지면 같은 레코드를
 * 무한히 다시 읽는다. 생성 실패는 {@code run_report_comments} 에 {@code FAILED} 로 남고
 * 시도 횟수로 관리하므로, 기록을 남기고 offset 은 넘긴다.
 */
@Component
@ConditionalOnProperty(name = "AI_COMMENT_ENABLED", havingValue = "true")
public class AiCommentListener {

    private static final Logger log = LoggerFactory.getLogger(AiCommentListener.class);

    private final ObjectMapper objectMapper;
    private final AiCommentService aiCommentService;

    public AiCommentListener(ObjectMapper objectMapper, AiCommentService aiCommentService) {
        this.objectMapper = objectMapper;
        this.aiCommentService = aiCommentService;
    }

    @KafkaListener(
            id = "ai-comment-run-report-ready",
            topics = "${AI_COMMENT_TOPIC:run.report.ready}",
            groupId = "${AI_COMMENT_GROUP:paceon-ai-comment}"
    )
    public void receive(ConsumerRecord<String, String> record) {
        AiCommentTriggerEvent event;
        try {
            event = AiCommentTriggerEvent.decode(objectMapper, record.key(), record.value());
        } catch (InvalidAiCommentTriggerException exception) {
            log.warn("계약을 벗어난 이벤트를 건너뜁니다. key={}, reason={}",
                    record.key(), exception.getMessage());
            return;
        }

        if (!event.ready()) {
            log.debug("아직 준비되지 않은 리포트입니다. run_id={}, status={}",
                    event.runId(), event.reportStatus());
            return;
        }

        try {
            if (event.runSessionId() != null) {
                aiCommentService.handle(event.runSessionId());
            } else {
                aiCommentService.handleByRunUuid(event.runId());
            }
        } catch (RuntimeException exception) {
            log.error("AI 코멘트 처리 중 오류가 발생했습니다. run_id={}", event.runId(), exception);
        }
    }
}

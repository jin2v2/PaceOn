package com.isixs.paceon.api.aicomment.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.aicomment.service.AiCommentService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AiCommentListenerTest {

    private static final String RUN_ID = "550e8400-e29b-41d4-a716-446655440000";

    @Mock
    AiCommentService aiCommentService;

    private AiCommentListener listener;

    @BeforeEach
    void setUp() {
        listener = new AiCommentListener(new ObjectMapper(), aiCommentService);
    }

    @Test
    void handlesAReadyReport() {
        listener.receive(record(RUN_ID, payload(RUN_ID, 9001L, "READY")));

        verify(aiCommentService).handle(9001L);
    }

    @Test
    void fallsBackToTheRunUuidWhenTheEventCarriesNoInternalId() {
        listener.receive(record(RUN_ID, payload(RUN_ID, null, "READY")));

        verify(aiCommentService).handleByRunUuid(UUID.fromString(RUN_ID));
    }

    @Test
    void ignoresAReportThatIsNotReady() {
        listener.receive(record(RUN_ID, payload(RUN_ID, 9001L, "FAILED")));

        verify(aiCommentService, never()).handle(any());
    }

    /**
     * 이 소비자에는 DLT 설정이 없다. 예외를 던지면 같은 레코드를 무한히 다시 읽으므로
     * 기록만 남기고 offset 을 넘긴다.
     */
    @Test
    void skipsAnEventWhoseKeyDoesNotMatchTheRunId() {
        assertThatCode(() -> listener.receive(record("다른-키", payload(RUN_ID, 9001L, "READY"))))
                .doesNotThrowAnyException();

        verify(aiCommentService, never()).handle(any());
    }

    @Test
    void skipsAnUnreadablePayload() {
        assertThatCode(() -> listener.receive(record(RUN_ID, "{")))
                .doesNotThrowAnyException();

        verify(aiCommentService, never()).handle(any());
    }

    @Test
    void doesNotLetAProcessingErrorStopTheConsumer() {
        org.mockito.BDDMockito.willThrow(new IllegalStateException("DB 오류"))
                .given(aiCommentService).handle(9001L);

        assertThatCode(() -> listener.receive(record(RUN_ID, payload(RUN_ID, 9001L, "READY"))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsAPayloadWithoutARunId() {
        assertThatThrownBy(() -> AiCommentTriggerEvent.decode(
                new ObjectMapper(), RUN_ID, "{\"user_id\":15}"))
                .isInstanceOf(InvalidAiCommentTriggerException.class);
    }

    @Test
    void treatsAMissingStatusAsReady() {
        AiCommentTriggerEvent event = AiCommentTriggerEvent.decode(
                new ObjectMapper(), RUN_ID, payload(RUN_ID, 9001L, null));

        assertThat(event.ready()).isTrue();
    }

    // ---------------------------------------------------------------- 보조

    private static ConsumerRecord<String, String> record(String key, String payload) {
        return new ConsumerRecord<>("run.report.ready", 0, 0L, key, payload);
    }

    private static String payload(String runId, Long runSessionId, String status) {
        StringBuilder json = new StringBuilder("{\"run_id\":\"").append(runId).append('"');
        if (runSessionId != null) {
            json.append(",\"run_session_id\":").append(runSessionId);
        }
        if (status != null) {
            json.append(",\"report_status\":\"").append(status).append('"');
        }
        return json.append(",\"user_id\":15}").toString();
    }
}

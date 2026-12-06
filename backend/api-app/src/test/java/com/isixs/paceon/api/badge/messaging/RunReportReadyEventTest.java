package com.isixs.paceon.api.badge.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunReportReadyEventTest {

    private static final String RUN_ID = "550e8400-e29b-41d4-a716-446655440000";
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void decodesFinalBackendContract() {
        String payload = """
                {
                  "run_id":"550e8400-e29b-41d4-a716-446655440000",
                  "run_session_id":9001,
                  "user_id":15,
                  "run_type":"DAILY",
                  "processed_at":"2026-09-15T12:42:08+09:00",
                  "report_status":"READY"
                }
                """;

        RunReportReadyEvent event = RunReportReadyEvent.decode(objectMapper, RUN_ID, payload);

        assertThat(event.runSessionId()).isEqualTo(9001L);
        assertThat(event.userId()).isEqualTo(15);
        assertThat(event.ready()).isTrue();
    }

    @Test
    void decodesDataServerV2ContractWithoutBackendSummaryFields() {
        String payload = """
                {
                  "event_id":"216f7e86-7c1e-4f62-8ac8-dcb11a5b18d4",
                  "event_version":2,
                  "run_id":"550e8400-e29b-41d4-a716-446655440000",
                  "user_id":15,
                  "algo_version":"v1",
                  "label":null,
                  "processed_at":"2026-09-15T03:42:08Z"
                }
                """;

        RunReportReadyEvent event = RunReportReadyEvent.decode(objectMapper, RUN_ID, payload);

        assertThat(event.runSessionId()).isNull();
        assertThat(event.ready()).isTrue();
    }

    @Test
    void rejectsEventWhoseKafkaKeyDoesNotMatchRunId() {
        String payload = """
                {
                  "run_id":"550e8400-e29b-41d4-a716-446655440000",
                  "user_id":15,
                  "processed_at":"2026-09-15T03:42:08Z"
                }
                """;

        assertThatThrownBy(() -> RunReportReadyEvent.decode(
                objectMapper,
                "f100892a-6b7e-4731-b9c3-49ca753ae66f",
                payload
        )).isInstanceOf(InvalidRunReportReadyEventException.class);
    }
}

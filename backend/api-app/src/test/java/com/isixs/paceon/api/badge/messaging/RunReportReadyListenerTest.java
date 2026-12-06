package com.isixs.paceon.api.badge.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.badge.service.BadgeAwardRejectedException;
import com.isixs.paceon.api.badge.service.BadgeAwardService;
import com.isixs.paceon.api.badge.service.BadgeAwardSummary;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class RunReportReadyListenerTest {

    private static final String RUN_ID = "550e8400-e29b-41d4-a716-446655440000";

    @Mock
    BadgeAwardService badgeAwardService;

    private RunReportReadyListener listener;

    @BeforeEach
    void setUp() {
        listener = new RunReportReadyListener(new ObjectMapper(), badgeAwardService);
    }

    @Test
    void propagatesInvalidEventSoErrorHandlerCanPublishItToDlt() {
        ConsumerRecord<String, String> record = record("different-key", readyPayload());

        assertThatThrownBy(() -> listener.receive(record))
                .isInstanceOf(InvalidRunReportReadyEventException.class);
        verifyNoInteractions(badgeAwardService);
    }

    @Test
    void propagatesPermanentBusinessRejectionSoErrorHandlerCanPublishItToDlt() {
        ConsumerRecord<String, String> record = record(RUN_ID, readyPayload());
        given(badgeAwardService.award(any()))
                .willThrow(new BadgeAwardRejectedException("user mismatch"));

        assertThatThrownBy(() -> listener.receive(record))
                .isInstanceOf(BadgeAwardRejectedException.class);
    }

    @Test
    void ignoresExplicitNonReadyEventWithoutAwardingBadges() {
        String payload = readyPayload().replace("\"READY\"", "\"FAILED\"");

        listener.receive(record(RUN_ID, payload));

        verifyNoInteractions(badgeAwardService);
    }

    @Test
    void awardsBadgesForReadyEvent() {
        given(badgeAwardService.award(any())).willReturn(new BadgeAwardSummary(17, 2));

        listener.receive(record(RUN_ID, readyPayload()));
    }

    private ConsumerRecord<String, String> record(String key, String payload) {
        return new ConsumerRecord<>("run.report.ready", 0, 1L, key, payload);
    }

    private String readyPayload() {
        return """
                {
                  "run_id":"550e8400-e29b-41d4-a716-446655440000",
                  "run_session_id":9001,
                  "user_id":15,
                  "processed_at":"2026-09-15T03:42:08Z",
                  "report_status":"READY"
                }
                """;
    }
}

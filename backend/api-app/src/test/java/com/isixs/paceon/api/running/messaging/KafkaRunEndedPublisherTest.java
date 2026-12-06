package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.common.tracing.RequestTraceFilter;
import com.isixs.paceon.api.running.exception.RunApiException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class KafkaRunEndedPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void publishesFinalRunEndedContractWithRunIdAsKey() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        KafkaRunEndedPublisher publisher = new KafkaRunEndedPublisher(
                kafkaTemplate,
                objectMapper,
                "run.ended",
                Duration.ofSeconds(3)
        );
        UUID runId = UUID.randomUUID();
        Instant endedAt = Instant.parse("2026-09-17T03:00:03Z");
        given(kafkaTemplate.send(any(ProducerRecord.class)))
                .willReturn(CompletableFuture.completedFuture(null));

        MDC.put(RequestTraceFilter.MDC_TRACE_ID, "trace-123");
        try {
            publisher.publishStreamComplete(runId, 9001L, 15, endedAt, 99L, 100);
        } finally {
            MDC.clear();
        }

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(
                ProducerRecord.class
        );
        verify(kafkaTemplate).send(recordCaptor.capture());
        ProducerRecord<String, String> record = recordCaptor.getValue();
        assertThat(record.topic()).isEqualTo("run.ended");
        assertThat(record.key()).isEqualTo(runId.toString());
        assertThat(header(record, "event_id")).isNotBlank();
        assertThat(header(record, "trace_id")).isEqualTo("trace-123");
        assertThat(header(record, "schema_version")).isEqualTo("1");
        JsonNode payload = objectMapper.readTree(record.value());
        assertThat(payload.get("run_id").asText()).isEqualTo(runId.toString());
        assertThat(payload.get("run_session_id").asLong()).isEqualTo(9001L);
        assertThat(payload.get("user_id").asInt()).isEqualTo(15);
        assertThat(payload.get("ended_at").asText()).isEqualTo("2026-09-17T03:00:03Z");
        assertThat(payload.get("last_sequence").asLong()).isEqualTo(99L);
        assertThat(payload.get("total_sample_count").asInt()).isEqualTo(100);
        assertThat(payload.get("reason").asText()).isEqualTo("STREAM_COMPLETE");
    }

    @Test
    void explainsPartialSuccessWhenKafkaPublishFails() {
        KafkaRunEndedPublisher publisher = new KafkaRunEndedPublisher(
                kafkaTemplate,
                new ObjectMapper().findAndRegisterModules(),
                "run.ended",
                Duration.ofSeconds(3)
        );
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> failed =
                new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("broker unavailable"));
        given(kafkaTemplate.send(any(ProducerRecord.class))).willReturn(failed);

        assertThatThrownBy(() -> publisher.publishStreamComplete(
                UUID.randomUUID(),
                9001L,
                15,
                Instant.parse("2026-09-17T03:00:03Z"),
                99L,
                100
        )).isInstanceOfSatisfying(RunApiException.class, exception -> {
            assertThat(exception.getCode()).isEqualTo("RUN_ENDED_UNAVAILABLE");
            assertThat(exception.getMessage())
                    .contains("종료 정보는 저장되었지만")
                    .contains("같은 요청으로 다시 시도");
        });
    }

    private String header(ProducerRecord<String, String> record, String name) {
        return new String(
                record.headers().lastHeader(name).value(),
                StandardCharsets.UTF_8
        );
    }
}

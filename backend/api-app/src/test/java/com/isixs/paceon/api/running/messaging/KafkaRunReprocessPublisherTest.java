package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Instant;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class KafkaRunReprocessPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void publishesRpeArrivedEventWithRunIdAsKey() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        KafkaRunReprocessPublisher publisher = new KafkaRunReprocessPublisher(
                kafkaTemplate,
                objectMapper,
                "run.reprocess",
                Duration.ofSeconds(3)
        );
        UUID runId = UUID.randomUUID();
        Instant requestedAt = Instant.parse("2026-09-17T03:00:00Z");
        given(kafkaTemplate.send(any(ProducerRecord.class)))
                .willReturn(CompletableFuture.completedFuture(null));

        publisher.publishRpeArrived(runId, 9001L, 15, requestedAt);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(
                ProducerRecord.class
        );
        verify(kafkaTemplate).send(recordCaptor.capture());
        ProducerRecord<String, String> record = recordCaptor.getValue();
        assertThat(record.topic()).isEqualTo("run.reprocess");
        assertThat(record.key()).isEqualTo(runId.toString());
        assertThat(record.headers().lastHeader("event_id")).isNotNull();
        assertThat(record.headers().lastHeader("trace_id")).isNotNull();
        assertThat(record.headers().lastHeader("schema_version")).isNotNull();
        JsonNode payload = objectMapper.readTree(record.value());
        assertThat(payload.get("run_id").asText()).isEqualTo(runId.toString());
        assertThat(payload.get("run_session_id").asLong()).isEqualTo(9001L);
        assertThat(payload.get("user_id").asInt()).isEqualTo(15);
        assertThat(payload.get("reason").asText()).isEqualTo("RPE_ARRIVED");
        assertThat(payload.get("requested_at").asText()).isEqualTo("2026-09-17T03:00:00Z");
    }

    @Test
    void reportsUnavailableWhenKafkaDoesNotAcknowledgeTheEvent() {
        KafkaRunReprocessPublisher publisher = new KafkaRunReprocessPublisher(
                kafkaTemplate,
                new ObjectMapper().findAndRegisterModules(),
                "run.reprocess",
                Duration.ofSeconds(3)
        );
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> failed =
                new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("broker unavailable"));
        given(kafkaTemplate.send(any(ProducerRecord.class))).willReturn(failed);

        assertThatThrownBy(() -> publisher.publishRpeArrived(
                UUID.randomUUID(),
                9001L,
                15,
                Instant.parse("2026-09-17T03:00:00Z")
        )).isInstanceOfSatisfying(
                com.isixs.paceon.api.running.exception.RunApiException.class,
                exception -> {
                    assertThat(exception.getCode()).isEqualTo("REPROCESS_UNAVAILABLE");
                    assertThat(exception.getMessage())
                            .contains("RPE는 저장되었지만")
                            .contains("같은 RPE 값으로 다시 시도");
                }
        );
    }
}

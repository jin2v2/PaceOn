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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class KafkaRunRawPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void publishesFinalRunRawContractAndKeepsRawBatchShape() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        KafkaRunRawPublisher publisher = publisher(objectMapper);
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBatch = rawBatch(runId, batchId);
        given(kafkaTemplate.send(any(ProducerRecord.class)))
                .willReturn(CompletableFuture.completedFuture(null));

        MDC.put(RequestTraceFilter.MDC_TRACE_ID, "trace-128");
        try {
            publisher.publish(
                    runId,
                    9001L,
                    15,
                    batchId,
                    179L,
                    179L,
                    1,
                    rawBatch,
                    Instant.parse("2026-09-17T03:00:04Z")
            );
        } finally {
            MDC.clear();
        }

        ProducerRecord<String, String> record = capturedRecords(1).get(0);
        assertThat(record.topic()).isEqualTo("run.raw");
        assertThat(record.key()).isEqualTo(runId.toString());
        assertThat(header(record, "event_id")).isNotBlank();
        assertThat(header(record, "trace_id")).isEqualTo("trace-128");
        assertThat(header(record, "schema_version")).isEqualTo("1");

        JsonNode payload = objectMapper.readTree(record.value());
        assertThat(payload.get("run_id").asText()).isEqualTo(runId.toString());
        assertThat(payload.get("run_session_id").asLong()).isEqualTo(9001L);
        assertThat(payload.get("user_id").asInt()).isEqualTo(15);
        assertThat(payload.get("batch_id").asText()).isEqualTo(batchId.toString());
        assertThat(payload.get("sequence_start").asLong()).isEqualTo(179L);
        assertThat(payload.get("sequence_end").asLong()).isEqualTo(179L);
        assertThat(payload.get("sample_count").asInt()).isEqualTo(1);
        assertThat(payload.get("received_at").asText()).isEqualTo("2026-09-17T03:00:04Z");
        assertThat(payload.get("raw_batch").get("schemaVersion").asInt()).isEqualTo(2);
        assertThat(payload.get("raw_batch").get("samples").get(0).get("heartRate").isNull())
                .isTrue();
    }

    @Test
    void reusesEventIdForTheSameBatch() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        KafkaRunRawPublisher publisher = publisher(objectMapper);
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] rawBatch = rawBatch(runId, batchId);
        given(kafkaTemplate.send(any(ProducerRecord.class)))
                .willReturn(CompletableFuture.completedFuture(null));

        publisher.publish(runId, 9001L, 15, batchId, 179L, 179L, 1, rawBatch,
                Instant.parse("2026-09-17T03:00:04Z"));
        publisher.publish(runId, 9001L, 15, batchId, 179L, 179L, 1, rawBatch,
                Instant.parse("2026-09-17T03:00:04Z"));

        List<ProducerRecord<String, String>> records = capturedRecords(2);
        assertThat(header(records.get(0), "event_id"))
                .isEqualTo(header(records.get(1), "event_id"));
    }

    @Test
    void explainsPartialSuccessWhenKafkaPublishFails() {
        KafkaRunRawPublisher publisher = publisher(new ObjectMapper().findAndRegisterModules());
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> failed =
                new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("broker unavailable"));
        given(kafkaTemplate.send(any(ProducerRecord.class))).willReturn(failed);

        assertThatThrownBy(() -> publisher.publish(
                runId,
                9001L,
                15,
                batchId,
                179L,
                179L,
                1,
                rawBatch(runId, batchId),
                Instant.parse("2026-09-17T03:00:04Z")
        )).isInstanceOfSatisfying(RunApiException.class, exception -> {
            assertThat(exception.getCode()).isEqualTo("RUN_RAW_UNAVAILABLE");
            assertThat(exception.getMessage())
                    .contains("배치는 저장되었지만")
                    .contains("같은 배치를 다시 시도");
        });
    }

    private KafkaRunRawPublisher publisher(ObjectMapper objectMapper) {
        return new KafkaRunRawPublisher(
                kafkaTemplate,
                objectMapper,
                "run.raw",
                Duration.ofSeconds(3)
        );
    }

    @SuppressWarnings("unchecked")
    private List<ProducerRecord<String, String>> capturedRecords(int expectedCalls) {
        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(
                ProducerRecord.class
        );
        verify(kafkaTemplate, times(expectedCalls)).send(captor.capture());
        return captor.getAllValues();
    }

    private byte[] rawBatch(UUID runId, UUID batchId) {
        return ("""
                {
                  "type":"RUN_METRICS_BATCH",
                  "schemaVersion":2,
                  "batchId":"%s",
                  "clientRunId":"%s",
                  "sequenceStart":179,
                  "sequenceEnd":179,
                  "sampleCount":1,
                  "samples":[{"seq":179,"heartRate":null}]
                }
                """).formatted(batchId, runId).getBytes(StandardCharsets.UTF_8);
    }

    private String header(ProducerRecord<String, String> record, String name) {
        return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }
}

package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.repository.RunRawPublisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class KafkaRunRawPublisher implements RunRawPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final Duration publishTimeout;

    public KafkaRunRawPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${paceon.running.kafka.raw-topic:run.raw}") String topic,
            @Value("${paceon.running.kafka.publish-timeout:3s}") Duration publishTimeout
    ) {
        if (publishTimeout == null || publishTimeout.isNegative() || publishTimeout.isZero()) {
            throw new IllegalArgumentException("Kafka publish timeout must be positive");
        }
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
        this.publishTimeout = publishTimeout;
    }

    @Override
    public void publish(
            UUID runId,
            Long runSessionId,
            Integer userId,
            UUID batchId,
            Long sequenceStart,
            Long sequenceEnd,
            Integer sampleCount,
            byte[] rawBatch,
            Instant receivedAt
    ) {
        try {
            JsonNode rawBatchJson = objectMapper.readTree(rawBatch);
            RunRawEvent event = new RunRawEvent(
                    runId,
                    runSessionId,
                    userId,
                    batchId,
                    sequenceStart,
                    sequenceEnd,
                    sampleCount,
                    rawBatchJson,
                    receivedAt
            );
            kafkaTemplate
                    .send(KafkaRunEventRecordFactory.createWithIdentity(
                            topic,
                            runId,
                            "run.raw:" + runId + ":" + batchId,
                            objectMapper.writeValueAsString(event)
                    ))
                    .get(publishTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw RunApiException.runRawUnavailable(exception);
        } catch (IOException | ExecutionException | TimeoutException | RuntimeException exception) {
            if (exception instanceof RunApiException runApiException) {
                throw runApiException;
            }
            throw RunApiException.runRawUnavailable(exception);
        }
    }
}

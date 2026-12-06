package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.repository.RunEndedPublisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class KafkaRunEndedPublisher implements RunEndedPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final Duration publishTimeout;

    public KafkaRunEndedPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${paceon.running.kafka.ended-topic:run.ended}") String topic,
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
    public void publishStreamComplete(
            UUID runId,
            Long runSessionId,
            Integer userId,
            Instant endedAt,
            long lastSequence,
            int totalSampleCount
    ) {
        RunEndedEvent event = RunEndedEvent.streamComplete(
                runId,
                runSessionId,
                userId,
                endedAt,
                lastSequence,
                totalSampleCount
        );
        try {
            kafkaTemplate
                    .send(KafkaRunEventRecordFactory.create(
                            topic,
                            runId,
                            "run.ended",
                            endedAt,
                            toJson(event)
                    ))
                    .get(publishTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw RunApiException.runEndedUnavailable(exception);
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            throw RunApiException.runEndedUnavailable(exception);
        }
    }

    private String toJson(RunEndedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw RunApiException.runEndedUnavailable(exception);
        }
    }
}

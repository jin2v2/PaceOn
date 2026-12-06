package com.isixs.paceon.api.running.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.exception.RunApiException;
import com.isixs.paceon.domain.running.repository.RunReprocessPublisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.UUID;

@Component
public class KafkaRunReprocessPublisher implements RunReprocessPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final Duration publishTimeout;

    public KafkaRunReprocessPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${paceon.running.kafka.reprocess-topic:run.reprocess}") String topic,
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
    public void publishRpeArrived(
            UUID runId,
            Long runSessionId,
            Integer userId,
            Instant requestedAt
    ) {
        RunReprocessEvent event = RunReprocessEvent.rpeArrived(
                runId,
                runSessionId,
                userId,
                requestedAt
        );
        try {
            kafkaTemplate
                    .send(KafkaRunEventRecordFactory.create(
                            topic,
                            runId,
                            "run.reprocess",
                            requestedAt,
                            toJson(event)
                    ))
                    .get(publishTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw RunApiException.reprocessUnavailable(exception);
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            throw RunApiException.reprocessUnavailable(exception);
        }
    }

    private String toJson(RunReprocessEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw RunApiException.reprocessUnavailable(exception);
        }
    }
}

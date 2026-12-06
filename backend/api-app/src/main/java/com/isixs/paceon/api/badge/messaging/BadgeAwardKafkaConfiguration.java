package com.isixs.paceon.api.badge.messaging;

import com.isixs.paceon.api.badge.service.BadgeAwardRejectedException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.time.Duration;

@Configuration
@ConditionalOnProperty(name = "paceon.badge.award.enabled", havingValue = "true")
public class BadgeAwardKafkaConfiguration {

    // DLT는 data-server topic-init에서 만든다. API 시작을 Kafka 관리 작업에 의존시키지 않는다.
    @Bean
    DefaultErrorHandler badgeAwardKafkaErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${paceon.badge.award.dlt-topic}") String dltTopic,
            @Value("${paceon.badge.award.retry-interval}") Duration retryInterval,
            @Value("${paceon.badge.award.max-retries}") long maxRetries
    ) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) -> new TopicPartition(dltTopic, record.partition())
        );
        DefaultErrorHandler errorHandler = new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(retryInterval.toMillis(), maxRetries)
        );
        errorHandler.addNotRetryableExceptions(
                InvalidRunReportReadyEventException.class,
                BadgeAwardRejectedException.class
        );
        return errorHandler;
    }
}

package com.isixs.paceon.api.badge.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.badge.service.BadgeAwardService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "paceon.badge.award.enabled", havingValue = "true")
public class RunReportReadyListener {

    private static final Logger log = LoggerFactory.getLogger(RunReportReadyListener.class);

    private final ObjectMapper objectMapper;
    private final BadgeAwardService badgeAwardService;

    public RunReportReadyListener(ObjectMapper objectMapper, BadgeAwardService badgeAwardService) {
        this.objectMapper = objectMapper;
        this.badgeAwardService = badgeAwardService;
    }

    @KafkaListener(
            id = "badge-award-run-report-ready",
            topics = "${paceon.badge.award.topic}",
            groupId = "${paceon.badge.award.group-id}"
    )
    public void receive(ConsumerRecord<String, String> record) {
        RunReportReadyEvent event = RunReportReadyEvent.decode(objectMapper, record.key(), record.value());

        if (!event.ready()) {
            log.debug("Ignoring non-ready run report event: runId={}, status={}", event.runId(), event.reportStatus());
            return;
        }

        var summary = badgeAwardService.award(event.toCommand());
        log.info(
                "Badge evaluation completed: runId={}, userId={}, evaluated={}, newlyEarned={}",
                event.runId(),
                event.userId(),
                summary.evaluatedCount(),
                summary.newlyEarnedCount()
        );
    }
}

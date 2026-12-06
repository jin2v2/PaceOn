package com.isixs.paceon.api.badge.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.badge.service.BadgeAwardCommand;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.UUID;

public record RunReportReadyEvent(
        UUID runId,
        Long runSessionId,
        Integer userId,
        Instant processedAt,
        String reportStatus
) {

    public static RunReportReadyEvent decode(ObjectMapper objectMapper, String key, String payload) {
        Objects.requireNonNull(objectMapper);
        if (payload == null || payload.isBlank()) {
            throw new InvalidRunReportReadyEventException("run.report.ready payload is empty");
        }

        try {
            JsonNode root = objectMapper.readTree(payload);
            UUID runId = UUID.fromString(requiredText(root, "run_id"));
            // 모델 토픽의 파티션 키는 run_id로 고정한다. 계약 위반 레코드는 리스너 에러 핸들러가 DLT로 보낸다.
            if (key == null || key.isBlank() || !runId.toString().equals(key)) {
                throw new InvalidRunReportReadyEventException("Kafka key must match run_id");
            }

            int userId = requiredPositiveInt(root, "user_id");
            Long runSessionId = optionalPositiveLong(root, "run_session_id");
            Instant processedAt = Instant.parse(requiredText(root, "processed_at"));
            String reportStatus = optionalText(root, "report_status");
            return new RunReportReadyEvent(runId, runSessionId, userId, processedAt, reportStatus);
        } catch (JsonProcessingException | DateTimeParseException | IllegalArgumentException exception) {
            if (exception instanceof InvalidRunReportReadyEventException invalidEvent) {
                throw invalidEvent;
            }
            throw new InvalidRunReportReadyEventException("invalid run.report.ready payload", exception);
        }
    }

    public boolean ready() {
        return reportStatus == null || "READY".equals(reportStatus);
    }

    public BadgeAwardCommand toCommand() {
        return new BadgeAwardCommand(runId, runSessionId, userId);
    }

    private static String requiredText(JsonNode root, String fieldName) {
        String value = optionalText(root, fieldName);
        if (value == null) {
            throw new InvalidRunReportReadyEventException(fieldName + " is required");
        }
        return value;
    }

    private static String optionalText(JsonNode root, String fieldName) {
        JsonNode value = root.get(fieldName);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw new InvalidRunReportReadyEventException(fieldName + " must be a non-empty string");
        }
        return value.textValue();
    }

    private static int requiredPositiveInt(JsonNode root, String fieldName) {
        JsonNode value = root.get(fieldName);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) {
            throw new InvalidRunReportReadyEventException(fieldName + " must be a positive integer");
        }
        return value.intValue();
    }

    private static Long optionalPositiveLong(JsonNode root, String fieldName) {
        JsonNode value = root.get(fieldName);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) {
            throw new InvalidRunReportReadyEventException(fieldName + " must be a positive integer");
        }
        return value.longValue();
    }
}

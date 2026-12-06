package com.isixs.paceon.api.running.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.exception.RunApiException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class RunBatchParser {

    private static final int MAX_SAMPLE_COUNT = 60;

    private final ObjectMapper objectMapper;

    public RunBatchParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    ParsedRunBatch parse(byte[] rawBody) {
        if (rawBody == null || rawBody.length == 0) {
            throw RunApiException.invalidBatch("요청 본문이 비어 있습니다.");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (IOException exception) {
            throw RunApiException.invalidBatch("요청 JSON 형식을 확인해 주세요.");
        }

        if (root == null || !root.isObject()) {
            throw RunApiException.invalidBatch("요청 본문은 JSON 객체여야 합니다.");
        }

        String type = requiredText(root, "type");
        if (!"RUN_METRICS_BATCH".equals(type)) {
            throw RunApiException.invalidBatch("type은 RUN_METRICS_BATCH여야 합니다.");
        }

        int schemaVersion = requiredInt(root, "schemaVersion");
        if (schemaVersion != 2) {
            throw RunApiException.invalidBatch("schemaVersion은 2여야 합니다.");
        }

        UUID batchId = requiredUuid(root, "batchId");
        UUID clientRunId = requiredUuid(root, "clientRunId");
        long sequenceStart = requiredNonNegativeLong(root, "sequenceStart");
        long sequenceEnd = requiredNonNegativeLong(root, "sequenceEnd");
        int sampleCount = requiredInt(root, "sampleCount");

        if (sampleCount < 1 || sampleCount > MAX_SAMPLE_COUNT) {
            throw RunApiException.invalidBatch("sampleCount는 1 이상 60 이하여야 합니다.");
        }

        JsonNode samples = required(root, "samples");
        if (!samples.isArray() || samples.size() < 1 || samples.size() > MAX_SAMPLE_COUNT) {
            throw RunApiException.invalidBatch("samples는 1개 이상 60개 이하여야 합니다.");
        }
        if (samples.size() != sampleCount) {
            throw RunApiException.invalidBatch("sampleCount와 samples 길이가 일치하지 않습니다.");
        }

        Map<Long, JsonNode> samplesBySequence = new LinkedHashMap<>();
        long expectedSequence = sequenceStart;

        for (int index = 0; index < samples.size(); index++) {
            JsonNode sample = samples.get(index);
            validateSample(sample);

            long sequence = requiredNonNegativeLong(sample, "seq");
            if (sequence != expectedSequence) {
                throw RunApiException.invalidBatch("samples의 seq는 오름차순으로 연속되어야 합니다.");
            }
            if (samplesBySequence.put(sequence, sample.deepCopy()) != null) {
                throw RunApiException.invalidBatch("samples에 중복된 seq가 있습니다.");
            }

            if (index < samples.size() - 1) {
                if (expectedSequence == Long.MAX_VALUE) {
                    throw RunApiException.invalidBatch("samples의 seq 범위를 확인해 주세요.");
                }
                expectedSequence++;
            }
        }

        if (expectedSequence != sequenceEnd) {
            throw RunApiException.invalidBatch("sequenceStart와 sequenceEnd가 samples 범위와 일치하지 않습니다.");
        }

        return new ParsedRunBatch(
                batchId,
                clientRunId,
                sequenceStart,
                sequenceEnd,
                sampleCount,
                Collections.unmodifiableMap(samplesBySequence)
        );
    }

    private void validateSample(JsonNode sample) {
        if (sample == null || !sample.isObject()) {
            throw RunApiException.invalidBatch("각 sample은 JSON 객체여야 합니다.");
        }

        requiredNonNegativeLong(sample, "seq");
        requiredDateTime(sample, "capturedAt");
        validateNullableObject(sample, "heartRate", this::validateHeartRate);
        validateNullableObject(sample, "pace", this::validatePace);
        validateNullableObject(sample, "speed", this::validateSpeed);
        validateNullableObject(sample, "distance", this::validateDistance);
        validateNullableObject(sample, "location", this::validateLocation);
        requiredText(sample, "state");
    }

    private void validateHeartRate(JsonNode value) {
        requiredIntegralNumber(value, "value");
        requiredDateTime(value, "sampledAt");
        requiredNullableText(value, "measurementStatus");
        requiredNullableText(value, "provider");
        requiredNullableText(value, "providerStatus");
    }

    private void validatePace(JsonNode value) {
        requiredNumber(value, "secondsPerKm");
        requiredDateTime(value, "sampledAt");
    }

    private void validateSpeed(JsonNode value) {
        requiredNumber(value, "metersPerSecond");
        requiredDateTime(value, "sampledAt");
    }

    private void validateDistance(JsonNode value) {
        requiredNumber(value, "meters");
        requiredDateTime(value, "calculatedAt");
    }

    private void validateLocation(JsonNode value) {
        requiredNumber(value, "latitude");
        requiredNumber(value, "longitude");
        requiredNullableNumber(value, "altitudeMeters");
        requiredNullableNumber(value, "bearingDegrees");
        requiredNullableNumber(value, "horizontalAccuracyMeters");
        requiredNullableNumber(value, "verticalAccuracyMeters");
        requiredDateTime(value, "sampledAt");
    }

    private void validateNullableObject(
            JsonNode object,
            String field,
            java.util.function.Consumer<JsonNode> validator
    ) {
        JsonNode value = required(object, field);
        if (value.isNull()) {
            return;
        }
        if (!value.isObject()) {
            throw RunApiException.invalidBatch(field + "는 객체 또는 null이어야 합니다.");
        }
        validator.accept(value);
    }

    private JsonNode required(JsonNode object, String field) {
        if (!object.has(field)) {
            throw RunApiException.invalidBatch(field + " 필드가 필요합니다.");
        }
        return object.get(field);
    }

    private String requiredText(JsonNode object, String field) {
        JsonNode value = required(object, field);
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw RunApiException.invalidBatch(field + "는 비어 있지 않은 문자열이어야 합니다.");
        }
        return value.textValue();
    }

    private UUID requiredUuid(JsonNode object, String field) {
        String value = requiredText(object, field);
        try {
            UUID uuid = UUID.fromString(value);
            if (!uuid.toString().equalsIgnoreCase(value)) {
                throw new IllegalArgumentException("non-canonical UUID");
            }
            return uuid;
        } catch (IllegalArgumentException exception) {
            throw RunApiException.invalidBatch(field + "는 UUID 형식이어야 합니다.");
        }
    }

    private int requiredInt(JsonNode object, String field) {
        JsonNode value = required(object, field);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw RunApiException.invalidBatch(field + "는 정수여야 합니다.");
        }
        return value.intValue();
    }

    private long requiredNonNegativeLong(JsonNode object, String field) {
        JsonNode value = required(object, field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw RunApiException.invalidBatch(field + "는 0 이상의 정수여야 합니다.");
        }
        return value.longValue();
    }

    private void requiredIntegralNumber(JsonNode object, String field) {
        if (!required(object, field).isIntegralNumber()) {
            throw RunApiException.invalidBatch(field + "는 정수여야 합니다.");
        }
    }

    private void requiredNumber(JsonNode object, String field) {
        if (!required(object, field).isNumber()) {
            throw RunApiException.invalidBatch(field + "는 숫자여야 합니다.");
        }
    }

    private void requiredNullableNumber(JsonNode object, String field) {
        JsonNode value = required(object, field);
        if (!value.isNull() && !value.isNumber()) {
            throw RunApiException.invalidBatch(field + "는 숫자 또는 null이어야 합니다.");
        }
    }

    private void requiredNullableText(JsonNode object, String field) {
        JsonNode value = required(object, field);
        if (!value.isNull() && !value.isTextual()) {
            throw RunApiException.invalidBatch(field + "는 문자열 또는 null이어야 합니다.");
        }
    }

    private void requiredDateTime(JsonNode object, String field) {
        String value = requiredText(object, field);
        try {
            OffsetDateTime.parse(value);
        } catch (DateTimeParseException exception) {
            throw RunApiException.invalidBatch(field + "는 ISO 8601 date-time 형식이어야 합니다.");
        }
    }

    record ParsedRunBatch(
            UUID batchId,
            UUID clientRunId,
            long sequenceStart,
            long sequenceEnd,
            int sampleCount,
            Map<Long, JsonNode> samplesBySequence
    ) {
        Instant firstCapturedAt() {
            return capturedAt(sequenceStart);
        }

        Instant capturedAt(long sequence) {
            JsonNode sample = samplesBySequence.get(sequence);
            if (sample == null) {
                return null;
            }
            return OffsetDateTime.parse(sample.get("capturedAt").textValue()).toInstant();
        }
    }
}

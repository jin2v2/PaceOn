package com.isixs.paceon.api.running.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.isixs.paceon.api.running.exception.RunApiException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunBatchParserTest {

    private final RunBatchParser parser = new RunBatchParser(new ObjectMapper());

    @Test
    void acceptsFilledWatchMetricsWithoutChangingValues() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] body = fullBatch(runId, batchId);

        RunBatchParser.ParsedRunBatch parsed = parser.parse(body);

        assertThat(parsed.clientRunId()).isEqualTo(runId);
        assertThat(parsed.batchId()).isEqualTo(batchId);
        assertThat(parsed.samplesBySequence().get(179L).path("heartRate").path("value").intValue())
                .isEqualTo(138);
        assertThat(parsed.samplesBySequence().get(179L).path("pace").path("secondsPerKm").doubleValue())
                .isEqualTo(534.96);
        assertThat(parsed.samplesBySequence().get(179L).path("location").path("altitudeMeters").isNull())
                .isTrue();
    }

    @Test
    void rejectsFilledMetricWhenRequiredFieldIsMissing() {
        UUID runId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        byte[] body = new String(fullBatch(runId, batchId), StandardCharsets.UTF_8)
                .replace("\"sampledAt\":\"2026-09-10T15:49:57.042Z\",", "")
                .getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parser.parse(body))
                .isInstanceOfSatisfying(RunApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_REQUEST")
                );
    }

    private byte[] fullBatch(UUID runId, UUID batchId) {
        return ("""
                {
                  "type":"RUN_METRICS_BATCH",
                  "schemaVersion":2,
                  "batchId":"%s",
                  "clientRunId":"%s",
                  "sequenceStart":179,
                  "sequenceEnd":179,
                  "sampleCount":1,
                  "samples":[
                    {
                      "seq":179,
                      "capturedAt":"2026-09-10T15:50:01.069Z",
                      "heartRate":{
                        "value":138,
                        "sampledAt":"2026-09-10T15:49:57.042Z",
                        "measurementStatus":"VALID",
                        "provider":"HEALTH_SERVICES",
                        "providerStatus":null
                      },
                      "pace":{
                        "secondsPerKm":534.96,
                        "sampledAt":"2026-09-10T15:50:01.170Z"
                      },
                      "speed":{
                        "metersPerSecond":1.86899995803833,
                        "sampledAt":"2026-09-10T15:50:01.170Z"
                      },
                      "distance":{
                        "meters":213.28199768066406,
                        "calculatedAt":"2026-09-10T15:50:01.069Z"
                      },
                      "location":{
                        "latitude":36.357124,
                        "longitude":127.3435524,
                        "altitudeMeters":null,
                        "bearingDegrees":0,
                        "horizontalAccuracyMeters":8,
                        "verticalAccuracyMeters":null,
                        "sampledAt":"2026-09-10T15:50:01.170Z"
                      },
                      "state":"ACTIVE"
                    }
                  ]
                }
                """).formatted(batchId, runId).getBytes(StandardCharsets.UTF_8);
    }
}

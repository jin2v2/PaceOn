package com.isixs.paceon.api.running.messaging;

import com.isixs.paceon.api.common.tracing.RequestTraceFilter;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.MDC;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

final class KafkaRunEventRecordFactory {

    static final String EVENT_ID_HEADER = "event_id";
    static final String TRACE_ID_HEADER = "trace_id";
    static final String SCHEMA_VERSION_HEADER = "schema_version";
    static final String SCHEMA_VERSION = "1";

    private KafkaRunEventRecordFactory() {
    }

    static ProducerRecord<String, String> create(
            String topic,
            UUID runId,
            String eventType,
            Instant eventTime,
            String payload
    ) {
        return createWithIdentity(
                topic,
                runId,
                eventType + ":" + runId + ":" + eventTime,
                payload
        );
    }

    static ProducerRecord<String, String> createWithIdentity(
            String topic,
            UUID runId,
            String eventIdentity,
            String payload
    ) {
        String eventId = UUID.nameUUIDFromBytes(
                eventIdentity.getBytes(StandardCharsets.UTF_8)
        ).toString();
        ProducerRecord<String, String> record = new ProducerRecord<>(
                topic,
                runId.toString(),
                payload
        );
        record.headers().add(header(EVENT_ID_HEADER, eventId));
        record.headers().add(header(TRACE_ID_HEADER, currentTraceId()));
        record.headers().add(header(SCHEMA_VERSION_HEADER, SCHEMA_VERSION));
        return record;
    }

    private static RecordHeader header(String name, String value) {
        return new RecordHeader(name, value.getBytes(StandardCharsets.UTF_8));
    }

    private static String currentTraceId() {
        String traceId = MDC.get(RequestTraceFilter.MDC_TRACE_ID);
        if (traceId == null || traceId.isBlank()) {
            traceId = MDC.get("trace_id");
        }
        return traceId == null || traceId.isBlank()
                ? UUID.randomUUID().toString()
                : traceId;
    }
}

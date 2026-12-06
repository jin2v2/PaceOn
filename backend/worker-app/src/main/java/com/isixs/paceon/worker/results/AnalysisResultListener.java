package com.isixs.paceon.worker.results;

import java.io.IOException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;

/** Java starts at analysis.completed. It has no raw input or model client dependency. */
public final class AnalysisResultListener {
    private final AnalysisResultSink sink;
    public AnalysisResultListener(AnalysisResultSink sink) { this.sink = sink; }

    @KafkaListener(id = "analysis-result-writer", topics = "${result-worker.topic}",
            groupId = "${result-worker.group}", containerFactory = "resultKafkaListenerContainerFactory")
    public void receive(ConsumerRecord<byte[], byte[]> record, Acknowledgment ack) throws IOException {
        AnalysisCompletedEvent event = AnalysisCompletedEvent.decode(record.value(), record.key());
        var headers = new java.util.HashMap<String, String>();
        for (var header : record.headers()) {
            if (header.value() == null || headers.put(header.key(),
                    new String(header.value(), java.nio.charset.StandardCharsets.UTF_8)) != null) {
                throw new IllegalArgumentException("Duplicate/null result header");
            }
        }
        if (!event.eventId().equals(headers.get("event_id")) || !"1".equals(headers.get("schema_version"))) {
            throw new IllegalArgumentException("Result Kafka headers differ from payload");
        }
        sink.accept(event);
        ack.acknowledge();
    }
}

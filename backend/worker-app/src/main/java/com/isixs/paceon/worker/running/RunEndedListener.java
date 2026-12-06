package com.isixs.paceon.worker.running;

import java.io.IOException;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;

public final class RunEndedListener {
    private final RunEndedService service;
    private final WorkerTelemetry telemetry;

    public RunEndedListener(RunEndedService service) {
        this(service, new WorkerTelemetry());
    }

    public RunEndedListener(RunEndedService service, WorkerTelemetry telemetry) {
        this.service = service;
        this.telemetry = telemetry;
    }

    @KafkaListener(id = "ended-local", topics = "${ended-worker.topic}",
            groupId = "${ended-worker.group}", containerFactory = "endedKafkaListenerContainerFactory")
    public void onMessage(ConsumerRecord<byte[], byte[]> record, Acknowledgment acknowledgment) throws IOException {
        long started = System.nanoTime();
        String phase = "decode";
        telemetry.record("received", Map.of("topic", record.topic(), "partition", record.partition(), "offset", record.offset()));
        try {
            RunEndedEvent event = RunEndedEvent.decode(record.value(), record.key());
            phase = "processing";
            service.handle(event);
            phase = "ack";
            try {
                acknowledgment.acknowledge();
            } catch (RuntimeException exc) {
                throw new RetryableInputException("RETRY_ACK", exc);
            }
            telemetry.record("acknowledged", Map.of("elapsed_ms", (System.nanoTime() - started) / 1_000_000));
        } catch (IOException | RuntimeException exc) {
            telemetry.record("delivery_failed", Map.of("phase", phase, "error_type", exc.getClass().getSimpleName(),
                    "elapsed_ms", (System.nanoTime() - started) / 1_000_000));
            throw exc;
        }
    }
}

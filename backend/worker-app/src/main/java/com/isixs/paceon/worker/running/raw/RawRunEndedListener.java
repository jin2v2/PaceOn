package com.isixs.paceon.worker.running.raw;

import com.isixs.paceon.worker.running.RetryableInputException;
import java.io.IOException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;

/** Separate v2 listener; it acknowledges only after result staging succeeds. */
public final class RawRunEndedListener {
    private final RawRunWorker worker;

    public RawRunEndedListener(RawRunWorker worker) { this.worker = worker; }

    @KafkaListener(id = "raw-ended-local", topics = "${raw-ended-worker.topic}",
            groupId = "${raw-ended-worker.group}", containerFactory = "rawEndedKafkaListenerContainerFactory")
    public void onMessage(ConsumerRecord<byte[], byte[]> record, Acknowledgment acknowledgment) throws IOException {
        RawRunEndedEvent event = RawRunEndedEvent.decode(record.value(), record.key());
        worker.handle(event);
        try {
            acknowledgment.acknowledge();
        } catch (RuntimeException exc) {
            throw new RetryableInputException("RETRY_ACK", exc);
        }
    }
}

package com.isixs.paceon.worker.running;

import org.apache.kafka.clients.consumer.ConsumerRecord;

/** Replace this boundary with a Kafka DLT publisher after topic ownership and retention are agreed. */
public interface RunEventQuarantine {
    void quarantine(ConsumerRecord<?, ?> record, Exception failure);
}

package com.isixs.paceon.worker.running;

import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.listener.BackOffHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerContainerPauseService;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.util.backoff.BackOff;

/** Supplies the failed record's partition to Spring's backoff callback before seeking for redelivery. */
final class PartitionPausingErrorHandler extends DefaultErrorHandler {
    private final PartitionBackOffHandler partitionBackOff;

    PartitionPausingErrorHandler(ConsumerRecordRecoverer recoverer, BackOff backOff,
                                 ListenerContainerPauseService pauseService) {
        this(new PartitionBackOffHandler(pauseService), recoverer, backOff);
    }

    private PartitionPausingErrorHandler(PartitionBackOffHandler partitionBackOff,
                                         ConsumerRecordRecoverer recoverer, BackOff backOff) {
        super(recoverer, backOff, partitionBackOff);
        this.partitionBackOff = partitionBackOff;
    }

    @Override
    public boolean handleOne(Exception failure, ConsumerRecord<?, ?> record, Consumer<?, ?> consumer,
                             MessageListenerContainer container) {
        partitionBackOff.select(record);
        try { return super.handleOne(failure, record, consumer, container); }
        finally { partitionBackOff.clear(); }
    }

    @Override
    public void handleRemaining(Exception failure, List<ConsumerRecord<?, ?>> records, Consumer<?, ?> consumer,
                                MessageListenerContainer container) {
        if (!records.isEmpty()) { partitionBackOff.select(records.get(0)); }
        try { super.handleRemaining(failure, records, consumer, container); }
        finally { partitionBackOff.clear(); }
    }

    private static final class PartitionBackOffHandler implements BackOffHandler {
        private final ListenerContainerPauseService pauseService;
        private final ThreadLocal<TopicPartition> selected = new ThreadLocal<>();

        private PartitionBackOffHandler(ListenerContainerPauseService pauseService) {
            this.pauseService = pauseService;
        }

        void select(ConsumerRecord<?, ?> record) {
            selected.set(new TopicPartition(record.topic(), record.partition()));
        }

        void clear() { selected.remove(); }

        @Override
        public void onNextBackOff(MessageListenerContainer container, Exception failure, long nextBackOff) {
            TopicPartition partition = selected.get();
            if (partition == null) { pauseService.pause(container, java.time.Duration.ofMillis(nextBackOff)); }
            else { pauseService.pausePartition(container, partition, java.time.Duration.ofMillis(nextBackOff)); }
        }
    }
}

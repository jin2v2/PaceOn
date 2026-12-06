package com.isixs.paceon.worker.results;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import com.isixs.paceon.worker.running.WorkerNaming;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.ContainerProperties;

@Configuration
@EnableKafka
@Profile("result-worker-local")
public class ResultWorkerConfiguration {
    @Bean AnalysisResultSink analysisResultSink(Environment env) throws IOException {
        return new LocalAnalysisResultSink(Path.of(env.getRequiredProperty("result-worker.staging-root")));
    }
    @Bean AnalysisResultListener analysisResultListener(AnalysisResultSink sink) {
        return new AnalysisResultListener(sink);
    }
    @Bean ConcurrentKafkaListenerContainerFactory<byte[], byte[]> resultKafkaListenerContainerFactory(Environment env) {
        new WorkerNaming("paceon.dev.", "paceon-dev-results-").verify(
                env.getRequiredProperty("result-worker.topic"), env.getRequiredProperty("result-worker.group"));
        var factory = new ConcurrentKafkaListenerContainerFactory<byte[], byte[]>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, env.getRequiredProperty("result-worker.bootstrap-servers"),
            ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
            ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 1,
            ConsumerConfig.MAX_PARTITION_FETCH_BYTES_CONFIG, AnalysisCompletedEvent.MAX_BYTES + 100_000,
            ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class,
            ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class)));
        factory.setConcurrency(1);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        factory.getContainerProperties().setSyncCommits(true);
        // A local invalid/conflicting result stops without skipping its offset. No fake READY/DLT success.
        factory.setCommonErrorHandler(new CommonContainerStoppingErrorHandler());
        return factory;
    }
}

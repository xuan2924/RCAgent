package io.rcagent.common;

import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.*;
import org.apache.kafka.clients.producer.ProducerConfig;

/** Separate producers reserve queue memory and metadata waits for their own workload. */
@Configuration
public class KafkaProducers {
    @Bean(destroyMethod="destroy")
    DefaultKafkaProducerFactory<String,String> diagnosisProducerFactory(KafkaProperties properties) {
        var config=properties.buildProducerProperties(null);
        config.put(ProducerConfig.BUFFER_MEMORY_CONFIG,4L*1024*1024);
        config.put(ProducerConfig.MAX_REQUEST_SIZE_CONFIG,8192);
        return new DefaultKafkaProducerFactory<>(config);
    }
    @Bean(destroyMethod="destroy")
    DefaultKafkaProducerFactory<String,String> telemetryProducerFactory(KafkaProperties properties) {
        var config=properties.buildProducerProperties(null);
        config.put(ProducerConfig.BUFFER_MEMORY_CONFIG,32L*1024*1024);
        config.put(ProducerConfig.MAX_REQUEST_SIZE_CONFIG,1024*1024);
        return new DefaultKafkaProducerFactory<>(config);
    }
    @Bean KafkaTemplate<String,String> diagnosisKafkaTemplate(@Qualifier("diagnosisProducerFactory") ProducerFactory<String,String> factory) { return new KafkaTemplate<>(factory); }
    @Bean KafkaTemplate<String,String> telemetryKafkaTemplate(@Qualifier("telemetryProducerFactory") ProducerFactory<String,String> factory) { return new KafkaTemplate<>(factory); }
}

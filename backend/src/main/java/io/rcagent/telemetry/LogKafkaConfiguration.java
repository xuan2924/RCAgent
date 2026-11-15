package io.rcagent.telemetry;

import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.kafka.config.*;
import org.springframework.kafka.core.*;
import org.springframework.kafka.listener.*;
import org.springframework.util.backoff.FixedBackOff;
import org.apache.kafka.clients.consumer.ConsumerConfig;

@Configuration
public class LogKafkaConfiguration {
    @Bean KafkaAdmin.NewTopics logTopics(TelemetryProperties config) {
        return new KafkaAdmin.NewTopics(TopicBuilder.name(config.logTopic()).partitions(2).replicas(1).config("retention.ms","604800000").build(),
                TopicBuilder.name(config.logTopic()+".invalid").partitions(1).replicas(1).config("retention.ms","604800000").build(),
                TopicBuilder.name(config.metricTopic()).partitions(2).replicas(1).config("retention.ms","604800000").build(),
                TopicBuilder.name(config.metricTopic()+".invalid").partitions(1).replicas(1).config("retention.ms","604800000").build());
    }
    @Bean(name={"logsContainerFactory","telemetryContainerFactory"}) ConcurrentKafkaListenerContainerFactory<String,String> logsContainerFactory(KafkaProperties properties) {
        var options=properties.buildConsumerProperties(null);
        options.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG,5);
        options.put(ConsumerConfig.FETCH_MAX_BYTES_CONFIG,5*1024*1024);
        var factory=new ConcurrentKafkaListenerContainerFactory<String,String>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(options));
        factory.setBatchListener(true);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.BATCH);
        factory.getContainerProperties().setPollTimeout(500);
        factory.setCommonErrorHandler(new DefaultErrorHandler(new FixedBackOff(3000,FixedBackOff.UNLIMITED_ATTEMPTS)));
        return factory;
    }
}

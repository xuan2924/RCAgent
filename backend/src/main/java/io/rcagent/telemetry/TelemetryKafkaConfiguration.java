package io.rcagent.telemetry;

import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.kafka.config.*;
import org.springframework.kafka.core.*;
import org.springframework.kafka.listener.*;
import org.springframework.util.backoff.FixedBackOff;
import org.apache.kafka.clients.consumer.ConsumerConfig;

@Configuration
public class TelemetryKafkaConfiguration {
    @Bean KafkaAdmin.NewTopics telemetryTopics(TelemetryProperties config) {
        var topics=new java.util.ArrayList<org.apache.kafka.clients.admin.NewTopic>();
        for (var name:java.util.List.of(config.logTopic(),config.metricTopic(),config.spanTopic())) {
            topics.add(topic(name,2)); topics.add(topic(name+".invalid",1));
        }
        return new KafkaAdmin.NewTopics(topics.toArray(org.apache.kafka.clients.admin.NewTopic[]::new));
    }
    private org.apache.kafka.clients.admin.NewTopic topic(String name,int partitions) {
        return TopicBuilder.name(name).partitions(partitions).replicas(1).config("retention.ms","604800000").build();
    }
    @Bean(name={"logsContainerFactory","telemetryContainerFactory"}) ConcurrentKafkaListenerContainerFactory<String,String> telemetryContainerFactory(KafkaProperties properties) {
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

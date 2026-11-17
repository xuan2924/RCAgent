package io.rcagent.task;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.*;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.FixedBackOff;

import java.util.concurrent.*;

@Configuration
@EnableScheduling
public class SchedulingConfiguration {
    @Bean
    NewTopic diagnosisTopic(SchedulingProperties config) {
        return TopicBuilder.name(config.topic()).partitions(2).replicas(1).build();
    }

    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2); // A slow broker publisher must not starve lease renewal.
        scheduler.setThreadNamePrefix("task-maintenance-");
        return scheduler;
    }

    @Bean(destroyMethod = "stop")
    DiagnosisPool diagnosisPool() {
        return new DiagnosisPool(java.time.Duration.ofSeconds(5));
    }

    @Bean
    DefaultErrorHandler taskKafkaErrors() {
        // Infrastructure errors must never be silently acknowledged after exhausted retries.
        return new DefaultErrorHandler(new FixedBackOff(3000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}

package io.rcagent.task;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import org.apache.kafka.clients.admin.NewTopic;
import java.util.concurrent.*;

@Configuration
@EnableScheduling
public class SchedulingConfiguration {
    @Bean NewTopic diagnosisTopic(SchedulingProperties config) { return TopicBuilder.name(config.topic()).partitions(2).replicas(1).build(); }
    @Bean ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2); // A slow broker publisher must not starve lease renewal.
        scheduler.setThreadNamePrefix("task-maintenance-");
        return scheduler;
    }
    @Bean(destroyMethod="shutdownNow") ThreadPoolExecutor diagnosisPool() {
        return new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2),
                Thread.ofPlatform().name("diagnosis-",0).factory(),new ThreadPoolExecutor.AbortPolicy());
    }
    @Bean DefaultErrorHandler taskKafkaErrors() {
        // Infrastructure errors must never be silently acknowledged after exhausted retries.
        return new DefaultErrorHandler(new FixedBackOff(3000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
    @Bean @ConditionalOnMissingBean(DiagnosticExecutor.class)
    DiagnosticExecutor unavailableExecutor() {
        // Explicit refusal, not a fake diagnosis. Ticket 12 supplies the real model runtime.
        return (id, token) -> { throw new BusinessException("DIAGNOSTICS_NOT_CONFIGURED", "诊断模型运行时尚未配置", HttpStatus.SERVICE_UNAVAILABLE); };
    }
}

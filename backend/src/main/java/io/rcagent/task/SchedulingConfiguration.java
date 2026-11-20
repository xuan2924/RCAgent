package io.rcagent.task;

import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableScheduling
public class SchedulingConfiguration {
    @Bean ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("task-maintenance-");
        return scheduler;
    }
    @Bean(destroyMethod = "stop") DiagnosisPool diagnosisPool() { return new DiagnosisPool(java.time.Duration.ofSeconds(5)); }
}

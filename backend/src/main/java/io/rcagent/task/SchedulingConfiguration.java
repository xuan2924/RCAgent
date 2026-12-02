package io.rcagent.task;

import java.time.Duration;
import javax.sql.DataSource;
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

    @Bean TaskWorker taskWorker(SchedulingProperties config, MyBatisExecutionStore store, TaskExecution execution,
            LeaseMaintenance maintenance, DataSource dataSource) {
        return new TaskWorker(config, store, execution, maintenance, dataSource,
                        Duration.ofSeconds(config.fallbackPollSeconds()), Duration.ofSeconds(config.heartbeatSeconds()))
                .autoStartup(config.workerEnabled());
    }
}

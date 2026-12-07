package io.rcagent.task;

import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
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
            LeaseMaintenance maintenance, ObjectProvider<DataSourceProperties> database) {
        return new TaskWorker(config, store, execution, maintenance, unpooledListener(database.getIfAvailable()),
                        Duration.ofSeconds(config.fallbackPollSeconds()), Duration.ofSeconds(config.heartbeatSeconds()))
                .autoStartup(config.workerEnabled());
    }

    /** LISTEN must never borrow from the Hikari pool; each reconnect opens one plain JDBC connection. */
    private static DataSource unpooledListener(DataSourceProperties database) {
        return database == null || database.getUrl() == null
                ? null
                : new DriverManagerDataSource(database.getUrl(), database.getUsername(), database.getPassword());
    }
}

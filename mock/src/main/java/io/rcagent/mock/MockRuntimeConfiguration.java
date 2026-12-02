package io.rcagent.mock;

import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.*;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

@Configuration
@EnableScheduling
public class MockRuntimeConfiguration {
    @Bean Clock sourceClock() { return Clock.systemUTC(); }
    @Bean ScenarioControl scenarioControl(Clock clock) { return new ScenarioControl(clock,UUID.randomUUID()); }
    @Bean OutboundEventInbox outboundEventInbox() { return new OutboundEventInbox(); }
    @Bean ScenarioGenerator scenarioGenerator(Clock clock,ScenarioControl control) { return new ScenarioGenerator(clock,UUID::randomUUID,control.snapshot()); }
    @Bean TelemetryPublisher telemetryPublisher(MockProperties config) { return new OtlpHttpPublisher(config); }
    @Bean EmissionLoop emissionLoop(ScenarioControl control,ScenarioGenerator generator,TelemetryPublisher publisher,MockProperties config) {
        return new EmissionLoop(control,generator,publisher,config.maxAttempts());
    }
    @Bean ThreadPoolTaskScheduler sourceScheduler() {
        var scheduler=new ThreadPoolTaskScheduler(); scheduler.setPoolSize(1); scheduler.setThreadNamePrefix("mock-source-");
        scheduler.setWaitForTasksToCompleteOnShutdown(false); scheduler.setAwaitTerminationSeconds(5);
        scheduler.setErrorHandler(error -> org.slf4j.LoggerFactory.getLogger(MockRuntimeConfiguration.class).error("Mock emission failed ({})",error.getClass().getSimpleName()));
        return scheduler;
    }
    @Bean SchedulingConfigurer sourceSchedule(EmissionLoop loop,MockProperties config,ThreadPoolTaskScheduler scheduler) {
        return tasks -> {
            tasks.setTaskScheduler(scheduler);
            if (config.enabled()) tasks.addFixedDelayTask(loop::tick,Duration.ofMillis(config.intervalMillis()));
        };
    }
}

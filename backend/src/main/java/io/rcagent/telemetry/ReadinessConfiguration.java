package io.rcagent.telemetry;

import org.springframework.context.annotation.*;
import java.time.Duration;

@Configuration
public class ReadinessConfiguration {
    @Bean DataReadiness dataReadiness(ReadinessProperties properties,ClickHouseReadinessProbe probe) {
        return new DataReadiness(properties.maximumAttempts(),Duration.ofMillis(properties.intervalMillis()),
                Duration.ofMillis(properties.retryBudgetMillis()),probe,Thread::sleep,System::nanoTime);
    }
}

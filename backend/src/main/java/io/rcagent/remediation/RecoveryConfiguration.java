package io.rcagent.remediation;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** Wall clock is injected so verification windows are deterministic in tests. */
@Configuration
public class RecoveryConfiguration {
    @Bean("recoveryClock")
    Clock recoveryClock() {
        return Clock.systemUTC();
    }
}

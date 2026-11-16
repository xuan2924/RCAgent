package io.rcagent.telemetry;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("rcagent.readiness")
public record ReadinessProperties(@Min(1) @Max(5) int maximumAttempts,
        @Min(100) @Max(5000) long intervalMillis,@Min(1000) @Max(60000) long retryBudgetMillis) {}

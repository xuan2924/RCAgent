package io.rcagent.task;

import jakarta.validation.constraints.*;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("rcagent.scheduling")
@Validated
public record SchedulingProperties(
        @Min(30) int leaseSeconds,
        @Min(60) @Max(600) int timeoutSeconds,
        @Min(1) @Max(10) int maxAttempts,
        @Min(1) int queueTimeoutSeconds,
        @Min(1) @Max(2) int maxActiveRuns,
        @Min(1) int manualMaxOpen,
        @Min(1) int alertMaxOpen) {
    public static SchedulingProperties defaults() { return new SchedulingProperties(60,600,3,600,2,8,56); }
}

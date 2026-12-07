package io.rcagent.task;

import jakarta.validation.constraints.*;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Local capacity and cluster-wide admission. Timeout, lease and attempt values deliberately live
 * only in the versioned runtime_config row a task pins at claim time.
 */
@ConfigurationProperties("rcagent.scheduling")
@Validated
public record SchedulingProperties(
        @Min(1) int queueTimeoutSeconds,
        @DefaultValue("4") @Min(1) @Max(64) int workerConcurrency,
        @DefaultValue("1") @Min(1) @Max(8) int maxActivePerService,
        /** 0 disables the global soft cap; a positive value serializes claims to keep the count exact. */
        @DefaultValue("0") @Min(0) int maxGlobalActiveRuns,
        @Min(1) int manualMaxOpen,
        @Min(1) int alertMaxOpen,
        @DefaultValue("5") @Min(1) int fallbackPollSeconds,
        @DefaultValue("10") @Min(1) int heartbeatSeconds,
        @DefaultValue("REDIS_PUBSUB") WakeupMode wakeupMode,
        @DefaultValue("true") boolean workerEnabled) {
    public static SchedulingProperties defaults() {
        return new SchedulingProperties(600, 4, 1, 0, 8, 56, 5, 10, WakeupMode.REDIS_PUBSUB, true);
    }
}

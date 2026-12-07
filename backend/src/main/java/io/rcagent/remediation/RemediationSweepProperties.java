package io.rcagent.remediation;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Orphan-approval reconciliation cadence. The sweep only advances rows whose deadline or dispatch
 * lease has already been exceeded; it never touches an in-flight approval inside its window.
 */
@Validated
@ConfigurationProperties("rcagent.remediation.sweep")
public record RemediationSweepProperties(
        @Min(1000) @Max(3600000) long pollMillis,
        @Min(10) @Max(86400) int consumedTimeoutSeconds,
        @Min(1) @Max(500) int batchSize) {}

package io.rcagent.remediation;

import jakarta.validation.constraints.*;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("rcagent.verification")
public record VerificationProperties(
        @Min(10) @Max(600) int observationSeconds,
        @Min(0) @Max(300) int ingestionGraceSeconds,
        @Min(0) @Max(60) int settleSeconds,
        @Min(3) @Max(100) int minSamples,
        @DecimalMin("0.0") @DecimalMax("1.0") double maxErrorRatio,
        @Min(0) @Max(100) int maxPending,
        @DecimalMin("0.0") @DecimalMax("1.0") double maxPoolUtilization) {}

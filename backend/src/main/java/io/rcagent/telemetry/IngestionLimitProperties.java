package io.rcagent.telemetry;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("rcagent.ingestion-limits")
public record IngestionLimitProperties(@DefaultValue("60") @Min(1) @Max(3600) int windowSeconds,
        @DefaultValue("120") @Min(1) @Max(100000) long requestsPerWindow) {
    /** Preserve existing environment bindings: one window's budget is the burst capacity. */
    public long capacity() {
        return requestsPerWindow;
    }

    public double refillPerSecond() {
        return (double) requestsPerWindow / windowSeconds;
    }
}

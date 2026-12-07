package io.rcagent.telemetry.read;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Independent read capacities: a saturated UI never consumes Agent or Recovery permits. */
@Validated
@ConfigurationProperties("rcagent.telemetry.read-bulkheads")
public record ReadBulkheadsProperties(
        @DefaultValue("16") @Min(1) int ui,
        @DefaultValue("8") @Min(1) int agent,
        @DefaultValue("4") @Min(1) int recovery,
        @DefaultValue("200ms") @NotNull Duration maxWait) {}

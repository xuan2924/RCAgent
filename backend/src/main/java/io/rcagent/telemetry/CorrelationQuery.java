package io.rcagent.telemetry;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record CorrelationQuery(@NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,@Size(max=128) String instance,
        @Pattern(regexp="(?!0{32}$)[0-9a-f]{32}") String traceId,@NotNull Instant start,@NotNull Instant end,
        @Pattern(regexp="[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}") String metricName,@NotNull MetricKind metricKind) {}

package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.traces.TraceId;
import jakarta.validation.constraints.*;
import java.time.Instant;

public record CorrelationQuery(@NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,@Size(max=128) String instance,
        @Pattern(regexp=TraceId.PATTERN) String traceId,@NotNull Instant start,@NotNull Instant end,
        @Pattern(regexp="[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}") String metricName,@NotNull MetricKind metricKind) {}

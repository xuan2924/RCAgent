package io.rcagent.telemetry.traces;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record TraceWindow(@NotNull @Pattern(regexp=TraceId.PATTERN) String traceId,@NotNull Instant start,@NotNull Instant end) {}

package io.rcagent.telemetry;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record TraceWindow(@NotNull @Pattern(regexp="(?!0{32}$)[0-9a-f]{32}") String traceId,@NotNull Instant start,@NotNull Instant end) {}

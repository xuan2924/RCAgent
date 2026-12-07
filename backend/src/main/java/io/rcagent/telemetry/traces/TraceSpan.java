package io.rcagent.telemetry.traces;

import io.rcagent.telemetry.read.TelemetryTime;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;

public record TraceSpan(
        @NotNull @Pattern(regexp="(?!0{32}$)[0-9a-f]{32}") String traceId,
        @NotNull @Pattern(regexp="(?!0{16}$)[0-9a-f]{16}") String spanId,
        @io.swagger.v3.oas.annotations.media.Schema(nullable = true) @Pattern(regexp="(?!0{16}$)[0-9a-f]{16}") String parentSpanId,
        @NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
        @NotBlank @Size(max=128) String instance,@NotBlank @Size(max=256) String name,
        @NotNull SpanKind kind,@NotNull Instant start,@NotNull Instant end,@NotNull SpanStatus status,
        @NotNull @Size(max=4096) String statusMessage,
        @NotNull @Size(max=64) Map<@NotBlank @Size(max=128) String,@NotNull @Size(max=4096) String> attributes) {
    public TraceSpan { if (attributes!=null) attributes=Collections.unmodifiableMap(new TreeMap<>(attributes)); }
    @AssertTrue @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isSupportedTiming() {
        return TelemetryTime.supported(start) && TelemetryTime.supportedEnd(end) && !end.isBefore(start)
                && java.time.Duration.between(start,end).compareTo(java.time.Duration.ofHours(24))<=0;
    }
}

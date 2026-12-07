package io.rcagent.telemetry.metrics;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;

public record MetricSample(@NotNull UUID eventId,@NotNull Instant timestamp,
        @NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
        @NotBlank @Size(max=128) String instance,
        @NotBlank @Pattern(regexp="[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}") String name,
        @NotNull MetricKind kind,@NotBlank @Pattern(regexp="[a-zA-Z0-9%/*._{}\\[\\]()-]{1,64}") String unit,
        @NotNull @Size(max=32) Map<@Pattern(regexp="[a-zA-Z_][a-zA-Z0-9_]{0,127}") String,@NotNull @Size(max=512) String> labels,
        @NotNull Double value) {
    public MetricSample { if (labels!=null) labels=Collections.unmodifiableMap(new TreeMap<>(labels)); }
}

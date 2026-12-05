package io.rcagent.telemetry.metrics;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.*;

public record MetricIdentity(
        @Schema(requiredMode = REQUIRED) String service,
        @Schema(requiredMode = REQUIRED) String instance,
        @Schema(requiredMode = REQUIRED) String name,
        @Schema(requiredMode = REQUIRED) MetricKind kind,
        @Schema(requiredMode = REQUIRED) String unit,
        @Schema(requiredMode = REQUIRED) Map<String,String> labels) {
    public MetricIdentity { labels=Collections.unmodifiableMap(new TreeMap<>(labels)); }
}

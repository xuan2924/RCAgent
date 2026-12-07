package io.rcagent.telemetry.signals;

import io.rcagent.alias.ServiceAliasService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** Metric catalog plus how the requested service name was resolved to a canonical service. */
public record MetricsResolvedView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ObservationDiscovery.MetricDescriptor> metrics,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant end,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String nextCursor,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ServiceAliasService.Resolution resolution) {
    static MetricsResolvedView of(ObservationDiscovery.MetricsResult result, ServiceAliasService.Resolution resolution) {
        return new MetricsResolvedView(result.metrics(), result.truncated(), result.start(), result.end(), result.nextCursor(), resolution);
    }
}

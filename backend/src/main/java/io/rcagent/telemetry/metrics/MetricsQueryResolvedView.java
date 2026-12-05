package io.rcagent.telemetry.metrics;

import io.rcagent.alias.ServiceAliasService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** Metric query result plus how the requested service name was resolved to a canonical service. */
public record MetricsQueryResolvedView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<MetricQueries.Series> series,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant end,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) MetricAggregation aggregation,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int bucketSeconds,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ServiceAliasService.Resolution resolution) {
    static MetricsQueryResolvedView of(MetricQueries.Result r, ServiceAliasService.Resolution resolution) {
        return new MetricsQueryResolvedView(r.series(), r.truncated(), r.state(), r.start(), r.end(),
                r.aggregation(), r.bucketSeconds(), resolution);
    }
}

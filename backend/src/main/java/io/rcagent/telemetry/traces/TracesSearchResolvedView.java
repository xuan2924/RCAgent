package io.rcagent.telemetry.traces;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.rcagent.alias.ServiceAliasService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** Trace search result plus how the requested service name was resolved to a canonical service. */
public record TracesSearchResolvedView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TraceMatch> traces,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant end,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ServiceAliasService.Resolution resolution) {
    @JsonProperty("traceCoverage")
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    public TraceCoverage traceCoverage() { return TraceCoverage.unknown(); }

    static TracesSearchResolvedView of(TraceQueries.SearchResult r, ServiceAliasService.Resolution resolution) {
        return new TracesSearchResolvedView(r.traces(), r.truncated(), r.state(), r.start(), r.end(), r.source(), resolution);
    }
}

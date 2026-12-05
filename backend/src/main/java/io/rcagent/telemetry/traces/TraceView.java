package io.rcagent.telemetry.traces;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

public record TraceView(
        @Schema(requiredMode = REQUIRED) String traceId,
        @Schema(requiredMode = REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state,
        @Schema(requiredMode = REQUIRED, allowableValues = {"UNKNOWN", "INCOMPLETE"}) String completeness,
        @Schema(requiredMode = REQUIRED) List<Node> nodes,
        @Schema(requiredMode = REQUIRED) List<String> missingParentIds,
        @Schema(requiredMode = REQUIRED) List<String> warnings,
        @Schema(requiredMode = REQUIRED) boolean truncated,
        @Schema(requiredMode = REQUIRED) Instant start,
        @Schema(requiredMode = REQUIRED) Instant end,
        @Schema(requiredMode = REQUIRED) String source) {
    @com.fasterxml.jackson.annotation.JsonProperty("traceCoverage")
    @Schema(requiredMode = REQUIRED)
    public TraceCoverage traceCoverage() { return TraceCoverage.unknown(); }

    @Schema(name = "TraceNode")
    public record Node(
            @Schema(requiredMode = REQUIRED) TraceSpan span,
            @Schema(requiredMode = REQUIRED) List<TraceSpan> conflictingVariants,
            @Schema(requiredMode = REQUIRED) int depth,
            @Schema(requiredMode = REQUIRED) double offsetMillis,
            @Schema(requiredMode = REQUIRED) double durationMillis,
            @Schema(requiredMode = REQUIRED) List<String> warnings) {}
}

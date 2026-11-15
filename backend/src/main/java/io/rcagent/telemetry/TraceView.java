package io.rcagent.telemetry;

import java.time.Instant;
import java.util.List;

public record TraceView(String traceId,String state,String completeness,List<Node> nodes,List<String> missingParentIds,
        List<String> warnings,boolean truncated,Instant start,Instant end,String source) {
    @com.fasterxml.jackson.annotation.JsonProperty("traceCoverage")
    public TraceCoverage traceCoverage() { return TraceCoverage.unknown(); }
    public record Node(TraceSpan span,List<TraceSpan> conflictingVariants,int depth,double offsetMillis,double durationMillis,List<String> warnings) {}
}

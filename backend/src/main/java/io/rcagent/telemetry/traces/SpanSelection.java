package io.rcagent.telemetry.traces;

import java.time.Instant;
import java.util.List;

/** A bounded selection derived from already validated trace search results. */
public record SpanSelection(List<String> traceIds,Instant start,Instant end,int limit) {
    public SpanSelection { traceIds=List.copyOf(traceIds); }
}

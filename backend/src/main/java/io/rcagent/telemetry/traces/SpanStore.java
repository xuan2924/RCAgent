package io.rcagent.telemetry.traces;

import java.util.List;

public interface SpanStore {
    void append(List<TraceSpan> spans);
    List<TraceSpan> trace(TraceWindow query);
    List<TraceMatch> search(TraceSearch query);
    List<TraceSpan> select(SpanSelection query);
}

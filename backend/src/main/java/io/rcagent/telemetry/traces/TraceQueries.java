package io.rcagent.telemetry.traces;

import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.time.*;
import java.util.List;

@Service
public class TraceQueries {
    public record SearchResult(List<TraceMatch> traces,boolean truncated,String state,Instant start,Instant end,String source) {
        @com.fasterxml.jackson.annotation.JsonProperty("traceCoverage")
        public TraceCoverage traceCoverage() { return TraceCoverage.unknown(); }
    }
    private final SpanStore store;
    private final Validator validator;
    public TraceQueries(SpanStore store,Validator validator) { this.store=store; this.validator=validator; }
    /** A parent Span outside the requested window is re-queried once, never beyond this margin on either side. */
    static final Duration PARENT_BACKFILL_MARGIN=Duration.ofMinutes(5);
    public TraceView trace(TraceWindow query) {
        validate(query,query.start(),query.end());
        var rows=store.trace(query);
        var missing=new java.util.HashSet<>(TraceAssembly.assemble(query,rows).missingParentIds());
        if (missing.isEmpty()) return TraceAssembly.assemble(query,rows);
        var wideStart=query.start().minus(PARENT_BACKFILL_MARGIN);
        var wideEnd=query.end().plus(PARENT_BACKFILL_MARGIN);
        if (!TelemetryTime.supported(wideStart) || !TelemetryTime.supportedEnd(wideEnd)) return TraceAssembly.assemble(query,rows);
        var wide=store.trace(new TraceWindow(query.traceId(),wideStart,wideEnd));
        // Only spans inside the margin that fill a missing parent (or one of its ancestors) are adopted; siblings are not pulled in.
        var byId=new java.util.HashMap<String,List<TraceSpan>>();
        for (var span:wide)
            if (!span.start().isBefore(wideStart) && span.start().isBefore(wideEnd)) byId.computeIfAbsent(span.spanId(),key -> new java.util.ArrayList<>()).add(span);
        var merged=new java.util.ArrayList<>(rows);
        var queue=new java.util.ArrayDeque<>(missing);
        var adopted=new java.util.HashSet<String>();
        while (!queue.isEmpty()) {
            String id=queue.poll();
            if (!adopted.add(id)) continue;
            for (var span:byId.getOrDefault(id,List.of())) {
                merged.add(span);
                if (span.parentSpanId()!=null) queue.add(span.parentSpanId());
            }
        }
        return TraceAssembly.assemble(query,merged);
    }
    public SearchResult search(TraceSearch query) {
        validate(query,query.start(),query.end());
        var rows=store.search(query);
        return new SearchResult(List.copyOf(rows.subList(0,Math.min(rows.size(),query.limit()))),rows.size()>query.limit(),rows.isEmpty()?"NO_DATA":"READY",query.start(),query.end(),"CLICKHOUSE");
    }
    private void validate(Object query,Instant start,Instant end) {
        if (!validator.validate(query).isEmpty() || !TelemetryTime.supported(start) || !TelemetryTime.supportedEnd(end)
                || !start.isBefore(end) || Duration.between(start,end).compareTo(Duration.ofHours(24))>0)
            throw new BusinessException("INVALID_QUERY","Trace 查询要求合法标识、递增且最长 24 小时的窗口及有界筛选条件",HttpStatus.BAD_REQUEST);
    }
}

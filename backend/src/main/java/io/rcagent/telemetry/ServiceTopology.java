package io.rcagent.telemetry;

import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;

@Service
public class ServiceTopology {
    private static final int TRACE_LIMIT=50, SPAN_LIMIT=2000, EXAMPLE_LIMIT=20;
    public record Node(String service,List<String> instances,int observedSpans,int errorSpans,int conflictingSpans) {}
    public record Example(String traceId,String parentSpanId,String spanId) {}
    public record Edge(String source,String target,int observedRelations,int errorRelations,List<Example> examples,boolean examplesTruncated) {}
    public record Issue(String traceId,List<String> warnings,List<String> missingParentIds) {}
    public record Result(List<Node> nodes,List<Edge> edges,List<Issue> issues,List<String> restrictions,List<String> candidateTraceIds,
            boolean truncated,String completeness,String state,Instant start,Instant end,String source) {
        @com.fasterxml.jackson.annotation.JsonProperty("traceCoverage")
        public TraceCoverage traceCoverage() { return TraceCoverage.unknown(); }
    }
    private final TraceQueries traces;
    private final SpanStore spans;
    public ServiceTopology(TraceQueries traces,SpanStore spans) { this.traces=traces; this.spans=spans; }
    public Result query(String service,String instance,Instant start,Instant end) {
        return query(service,instance,start,end,() -> {});
    }
    public Result query(String service,String instance,Instant start,Instant end,Runnable control) {
        control.run();
        var candidates=traces.search(new TraceSearch(service,instance,start,end,null,TRACE_LIMIT));
        var ids=candidates.traces().stream().map(TraceMatch::traceId).toList();
        control.run();
        var found=ids.isEmpty()?List.<TraceSpan>of():spans.select(new SpanSelection(ids,start,end,SPAN_LIMIT));
        control.run();
        var restrictions=new ArrayList<String>();
        if (candidates.truncated()) restrictions.add("TRACE_SELECTION_TRUNCATED");
        if (found.size()>SPAN_LIMIT) restrictions.add("SPAN_SELECTION_TRUNCATED");
        var grouped=new LinkedHashMap<String,List<TraceSpan>>();
        for (var span:found.subList(0,Math.min(found.size(),SPAN_LIMIT))) grouped.computeIfAbsent(span.traceId(),key -> new ArrayList<>()).add(span);
        if (grouped.size()<ids.size()) restrictions.add("SELECTED_TRACES_MISSING");
        var nodes=new TreeMap<String,NodeTotals>();
        var edges=new LinkedHashMap<EdgeKey,EdgeTotals>();
        var issues=new ArrayList<Issue>();
        boolean truncated=candidates.truncated() || found.size()>SPAN_LIMIT, incomplete=!restrictions.isEmpty();
        for (var entry:grouped.entrySet()) {
            var trace=TraceAssembly.assemble(new TraceWindow(entry.getKey(),start,end),entry.getValue());
            truncated|=trace.truncated(); incomplete|=trace.completeness().equals("INCOMPLETE");
            if (!trace.warnings().isEmpty()) issues.add(new Issue(trace.traceId(),trace.warnings(),trace.missingParentIds()));
            var index=new HashMap<String,TraceView.Node>();
            for (var node:trace.nodes()) {
                index.put(node.span().spanId(),node);
                boolean conflict=!node.conflictingVariants().isEmpty();
                addNode(nodes,node.span(),conflict);
                for (var alternative:node.conflictingVariants()) addNode(nodes,alternative,true);
            }
            for (var node:trace.nodes()) {
                if (node.depth()==0) continue; // Only edges retained by the common reconstruction are authoritative.
                var parent=index.get(node.span().parentSpanId()).span();
                if (parent.service().equals(node.span().service())) continue;
                var key=new EdgeKey(parent.service(),node.span().service());
                var totals=edges.computeIfAbsent(key,ignored -> new EdgeTotals());
                totals.count++; if (node.span().status()==SpanStatus.ERROR) totals.errors++;
                if (totals.examples.size()<EXAMPLE_LIMIT) totals.examples.add(new Example(trace.traceId(),parent.spanId(),node.span().spanId()));
            }
        }
        var nodeViews=nodes.entrySet().stream().map(entry -> entry.getValue().view(entry.getKey())).toList();
        var edgeViews=edges.entrySet().stream().map(entry -> entry.getValue().view(entry.getKey()))
                .sorted(Comparator.comparing(Edge::source).thenComparing(Edge::target)).toList();
        return new Result(nodeViews,edgeViews,List.copyOf(issues),List.copyOf(restrictions),ids,truncated,incomplete?"INCOMPLETE":"UNKNOWN",
                nodes.isEmpty()?"NO_DATA":"READY",start,end,"CLICKHOUSE");
    }
    private static void addNode(Map<String,NodeTotals> nodes,TraceSpan span,boolean conflict) {
        var totals=nodes.computeIfAbsent(span.service(),ignored -> new NodeTotals());
        var key=new SpanKey(span.traceId(),span.spanId());
        totals.ids.add(key); totals.instances.add(span.instance());
        if (span.status()==SpanStatus.ERROR) totals.errors.add(key);
        if (conflict) totals.conflicts.add(key);
    }
    private record SpanKey(String traceId,String spanId) {}
    private record EdgeKey(String source,String target) {}
    private static final class NodeTotals {
        final Set<SpanKey> ids=new HashSet<>(), errors=new HashSet<>(), conflicts=new HashSet<>();
        final Set<String> instances=new TreeSet<>();
        Node view(String service) { return new Node(service,List.copyOf(instances),ids.size(),errors.size(),conflicts.size()); }
    }
    private static final class EdgeTotals {
        int count, errors;
        final List<Example> examples=new ArrayList<>();
        Edge view(EdgeKey key) { return new Edge(key.source(),key.target(),count,errors,List.copyOf(examples),count>examples.size()); }
    }
}

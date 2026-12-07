package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.traces.SpanSelection;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.SpanStore;
import io.rcagent.telemetry.traces.TraceAssembly;
import io.rcagent.telemetry.traces.TraceCoverage;
import io.rcagent.telemetry.traces.TraceMatch;
import io.rcagent.telemetry.traces.TraceQueries;
import io.rcagent.telemetry.traces.TraceSearch;
import io.rcagent.telemetry.traces.TraceSpan;
import io.rcagent.telemetry.traces.TraceView;
import io.rcagent.telemetry.traces.TraceWindow;
import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;

@Service
public class ServiceTopology {
    private static final int TRACE_LIMIT=50, SPAN_LIMIT=2000, EXAMPLE_LIMIT=20;
    @Schema(name = "ServiceNode")
    public record Node(@Schema(requiredMode = REQUIRED) String service,@Schema(requiredMode = REQUIRED) List<String> instances,
            @Schema(requiredMode = REQUIRED) int observedSpans,@Schema(requiredMode = REQUIRED) int errorSpans,
            @Schema(requiredMode = REQUIRED) int conflictingSpans) {}
    @Schema(name = "ServiceEdgeExample")
    public record Example(@Schema(requiredMode = REQUIRED) String traceId,@Schema(requiredMode = REQUIRED) String parentSpanId,
            @Schema(requiredMode = REQUIRED) String spanId) {}
    @Schema(name = "ServiceEdge")
    public record Edge(@Schema(requiredMode = REQUIRED) String source,@Schema(requiredMode = REQUIRED) String target,
            @Schema(requiredMode = REQUIRED) int observedRelations,@Schema(requiredMode = REQUIRED) int errorRelations,
            @Schema(requiredMode = REQUIRED) List<Example> examples,@Schema(requiredMode = REQUIRED) boolean examplesTruncated) {}
    @Schema(name = "TopologyIssue")
    public record Issue(@Schema(requiredMode = REQUIRED) String traceId,@Schema(requiredMode = REQUIRED) List<String> warnings,
            @Schema(requiredMode = REQUIRED) List<String> missingParentIds) {}
    @Schema(name = "ServiceTopology")
    public record Result(@Schema(requiredMode = REQUIRED) List<Node> nodes,@Schema(requiredMode = REQUIRED) List<Edge> edges,
            @Schema(requiredMode = REQUIRED) List<Issue> issues,@Schema(requiredMode = REQUIRED) List<String> restrictions,
            @Schema(requiredMode = REQUIRED) List<String> candidateTraceIds,@Schema(requiredMode = REQUIRED) boolean truncated,
            @Schema(requiredMode = REQUIRED, allowableValues = {"UNKNOWN", "INCOMPLETE"}) String completeness,
            @Schema(requiredMode = REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state,
            @Schema(requiredMode = REQUIRED) Instant start,@Schema(requiredMode = REQUIRED) Instant end,
            @Schema(requiredMode = REQUIRED) String source) {
        @com.fasterxml.jackson.annotation.JsonProperty("traceCoverage")
        @Schema(requiredMode = REQUIRED)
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
                var dependency=externalDependency(node.span());
                if (dependency!=null) {
                    addDependencyNode(nodes,node.span(),dependency);
                    var dependencyEdge=edges.computeIfAbsent(new EdgeKey(node.span().service(),dependency),ignored -> new EdgeTotals());
                    dependencyEdge.count++; if (node.span().status()==SpanStatus.ERROR) dependencyEdge.errors++;
                    if (dependencyEdge.examples.size()<EXAMPLE_LIMIT)
                        dependencyEdge.examples.add(new Example(trace.traceId(),node.span().spanId(),node.span().spanId()));
                }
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
    /** Client-side remote dependency evidence turns DB/Redis/Kafka/external API calls into virtual topology nodes. */
    private static String externalDependency(TraceSpan span) {
        if (span.kind()!=io.rcagent.telemetry.traces.SpanKind.CLIENT
                && span.kind()!=io.rcagent.telemetry.traces.SpanKind.PRODUCER
                && span.kind()!=io.rcagent.telemetry.traces.SpanKind.CONSUMER) return null;
        var attributes=span.attributes();
        String db=attributes.get("db.system");
        if (db!=null && !db.isBlank()) return "db:"+db;
        String messaging=attributes.get("messaging.system");
        if (messaging!=null && !messaging.isBlank()) return "mq:"+messaging;
        String peer=attributes.get("peer.service");
        if (peer!=null && !peer.isBlank()) return "peer:"+peer;
        String address=attributes.get("server.address");
        if (address!=null && !address.isBlank()) return "host:"+address;
        return null;
    }
    private static void addDependencyNode(Map<String,NodeTotals> nodes,TraceSpan span,String dependency) {
        var totals=nodes.computeIfAbsent(dependency,ignored -> new NodeTotals());
        var key=new SpanKey(span.traceId(),span.spanId()+":"+dependency);
        totals.ids.add(key); totals.instances.add("external");
        if (span.status()==SpanStatus.ERROR) totals.errors.add(key);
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

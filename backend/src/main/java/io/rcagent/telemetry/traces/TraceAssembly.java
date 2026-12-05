package io.rcagent.telemetry.traces;

import java.time.Duration;
import java.util.*;

/** Reconstruct only observed, unambiguous parent edges; never infer edges from timing. */
public final class TraceAssembly {
    static final int MAX_VARIANTS=1000;
    private TraceAssembly() {}
    public static TraceView assemble(TraceWindow query,List<TraceSpan> input) {
        boolean truncated=input.size()>MAX_VARIANTS;
        var spans=input.subList(0,Math.min(input.size(),MAX_VARIANTS)).stream()
                .sorted(Comparator.comparing(TraceSpan::start).thenComparing(TraceSpan::spanId)).toList();
        var variants=new LinkedHashMap<String,LinkedHashSet<TraceSpan>>();
        for (var span:spans) variants.computeIfAbsent(span.spanId(),key -> new LinkedHashSet<>()).add(span);
        var observed=new LinkedHashMap<String,TraceSpan>();
        variants.forEach((id,rows) -> observed.put(id,rows.getFirst()));
        var warnings=new TreeSet<String>();
        var nodeWarnings=new HashMap<String,TreeSet<String>>();
        for (var id:observed.keySet()) nodeWarnings.put(id,new TreeSet<>());
        var missing=new TreeSet<String>();
        // References in conflicting versions are evidence too, even when no edge is safe to use.
        for (var span:spans) {
            String parent=span.parentSpanId();
            if (parent!=null && !observed.containsKey(parent)) {
                missing.add(parent); flag(span.spanId(),"MISSING_PARENT",nodeWarnings,warnings);
            }
        }
        var parents=new HashMap<String,String>();
        for (var span:observed.values()) {
            String id=span.spanId(), parent=span.parentSpanId();
            if (variants.get(id).size()>1) flag(id,"CONFLICTING_SPAN_ID",nodeWarnings,warnings);
            if (parent==null) continue;
            if (!observed.containsKey(parent)) continue;
            if (variants.get(parent).size()>1) { flag(id,"AMBIGUOUS_PARENT",nodeWarnings,warnings); continue; }
            if (variants.get(id).size()>1) continue;
            parents.put(id,parent);
            var parentSpan=observed.get(parent);
            if (span.start().isBefore(parentSpan.start()) || span.end().isAfter(parentSpan.end()))
                flag(id,"TIMING_OUTSIDE_PARENT",nodeWarnings,warnings);
        }
        // A parent pointer graph needs no recursive traversal or generic graph framework.
        var done=new HashSet<String>();
        var cycles=new HashSet<String>();
        for (var id:observed.keySet()) {
            var trail=new LinkedHashMap<String,Integer>();
            String cursor=id;
            while (cursor!=null && !done.contains(cursor) && !trail.containsKey(cursor)) {
                trail.put(cursor,trail.size()); cursor=parents.get(cursor);
            }
            if (cursor!=null && trail.containsKey(cursor)) {
                int first=trail.get(cursor);
                trail.forEach((member,index) -> { if (index>=first) cycles.add(member); });
            }
            done.addAll(trail.keySet());
        }
        for (var id:cycles) { parents.remove(id); flag(id,"CYCLE",nodeWarnings,warnings); }
        var children=new HashMap<String,List<String>>();
        var roots=new ArrayList<String>();
        for (var id:observed.keySet()) {
            String parent=parents.get(id);
            if (parent==null) roots.add(id);
            else children.computeIfAbsent(parent,key -> new ArrayList<>()).add(id);
        }
        if (roots.size()>1) warnings.add("MULTIPLE_ROOTS");
        if (truncated) warnings.add("TRUNCATED");
        var nodes=new ArrayList<TraceView.Node>();
        var stack=new ArrayDeque<Position>();
        for (int i=roots.size()-1;i>=0;i--) stack.push(new Position(roots.get(i),0));
        while (!stack.isEmpty()) {
            var position=stack.pop();
            var span=observed.get(position.id());
            var alternatives=variants.get(position.id()).stream().skip(1).toList();
            nodes.add(new TraceView.Node(span,alternatives,position.depth(),Duration.between(spans.getFirst().start(),span.start()).toNanos()/1_000_000.0,
                    Duration.between(span.start(),span.end()).toNanos()/1_000_000.0,List.copyOf(nodeWarnings.get(position.id()))));
            var descendants=children.getOrDefault(position.id(),List.of());
            for (int i=descendants.size()-1;i>=0;i--) stack.push(new Position(descendants.get(i),position.depth()+1));
        }
        boolean incomplete=warnings.stream().anyMatch(warning -> !warning.equals("TIMING_OUTSIDE_PARENT"));
        return new TraceView(query.traceId(),nodes.isEmpty()?"NO_DATA":"READY",incomplete?"INCOMPLETE":"UNKNOWN",List.copyOf(nodes),
                List.copyOf(missing),List.copyOf(warnings),truncated,query.start(),query.end(),"CLICKHOUSE");
    }
    private static void flag(String id,String warning,Map<String,TreeSet<String>> nodes,Set<String> all) { nodes.get(id).add(warning); all.add(warning); }
    private record Position(String id,int depth) {}
}

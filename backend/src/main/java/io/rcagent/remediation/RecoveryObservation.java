package io.rcagent.remediation;

import io.rcagent.telemetry.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Deterministic assessment across observed identities; neither a phase switch nor missing data proves recovery. */
@Component
public class RecoveryObservation {
    public record Scope(UUID epoch, long revision, Instant start, Instant end, VerificationProperties criteria) {}
    public record Result(String verdict, String reason, Map<String,Double> values) {}
    private final MetricQueries metrics;
    public RecoveryObservation(MetricQueries metrics) { this.metrics=metrics; }
    public Result evaluate(Scope scope) {
        try {
            var selections=List.of(
                selection(scope,"mock-orders","mock.scenario.revision",MetricKind.GAUGE),
                selection(scope,"mock-orders","http.server.request.count",MetricKind.COUNTER),
                selection(scope,"mock-orders","log.error.count",MetricKind.COUNTER),
                selection(scope,"mock-gateway","mock.scenario.revision",MetricKind.GAUGE),
                selection(scope,"mock-gateway","http.server.request.count",MetricKind.COUNTER),
                selection(scope,"mock-gateway","log.error.count",MetricKind.COUNTER),
                selection(scope,"mock-orders","db.client.connection.pending_requests",MetricKind.GAUGE),
                selection(scope,"mock-orders","db.client.connection.count",MetricKind.GAUGE),
                selection(scope,"mock-orders","db.client.connection.max",MetricKind.GAUGE));
            var batch=metrics.queryBatch(selections);
            var loaded=new HashMap<String,MetricQueries.Result>();
            for(int i=0;i<selections.size();i++) loaded.put(selections.get(i).service()+"/"+selections.get(i).name(),batch.get(i));
            var values=new LinkedHashMap<String,Double>();
            for (String service:List.of("mock-orders","mock-gateway")) {
                var revision=points(loaded,scope,service,"mock.scenario.revision",MetricKind.GAUGE,"1",Map.of("source","mock"));
                if (revision.values().stream().anyMatch(value -> value!=scope.revision())) return insufficient("SOURCE_REVISION_CHANGED");
                var requests=points(loaded,scope,service,"http.server.request.count",MetricKind.COUNTER,"1",Map.of("source","mock"));
                var errors=points(loaded,scope,service,"log.error.count",MetricKind.COUNTER,"1",Map.of("source","mock"));
                var times=new TreeSet<>(revision.keySet()); times.retainAll(requests.keySet()); times.retainAll(errors.keySet());
                coverage(scope,times);
                double count=delta(requests,times), errorCount=delta(errors,times);
                if (count<=0 || errorCount<0 || errorCount>count) return insufficient("COUNTER_RESET_OR_NO_REQUESTS");
                values.put(service+".requests",count); values.put(service+".errorRatio",errorCount/count);
            }
            var revision=points(loaded,scope,"mock-orders","mock.scenario.revision",MetricKind.GAUGE,"1",Map.of("source","mock"));
            var pending=points(loaded,scope,"mock-orders","db.client.connection.pending_requests",MetricKind.GAUGE,"1",Map.of("source","mock"));
            var used=points(loaded,scope,"mock-orders","db.client.connection.count",MetricKind.GAUGE,"{connection}",Map.of("source","mock","state","used"));
            var max=points(loaded,scope,"mock-orders","db.client.connection.max",MetricKind.GAUGE,"{connection}",Map.of("source","mock"));
            var times=new TreeSet<>(revision.keySet()); times.retainAll(pending.keySet()); times.retainAll(used.keySet()); times.retainAll(max.keySet());
            coverage(scope,times);
            double peakPending=0, peakUtilization=0;
            for (var time:times) {
                if (pending.get(time)<0 || used.get(time)<0 || max.get(time)<=0 || used.get(time)>max.get(time)) return insufficient("INVALID_POOL_SAMPLES");
                peakPending=Math.max(peakPending,pending.get(time)); peakUtilization=Math.max(peakUtilization,used.get(time)/max.get(time));
            }
            values.put("pool.peakPending",peakPending); values.put("pool.peakUtilization",peakUtilization);
            boolean recovered=values.get("mock-orders.errorRatio")<=scope.criteria().maxErrorRatio()
                && values.get("mock-gateway.errorRatio")<=scope.criteria().maxErrorRatio()
                && peakPending<=scope.criteria().maxPending() && peakUtilization<=scope.criteria().maxPoolUtilization();
            return new Result(recovered?"SIMULATED_RECOVERED":"NOT_RECOVERED",recovered?"OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS":"OBSERVED_LIMIT_EXCEEDED",Map.copyOf(values));
        } catch (Insufficient missing) { return insufficient(missing.getMessage()); }
    }
    private static MetricQuery selection(Scope scope,String service,String name,MetricKind kind) {
        return new MetricQuery(service,name,kind,service+":"+scope.epoch(),scope.start(),scope.end(),MetricAggregation.RAW,1,2000);
    }
    private NavigableMap<Instant,Double> points(Map<String,MetricQueries.Result> loaded,Scope scope,String service,String name,MetricKind kind,String unit,Map<String,String> labels) {
        var result=loaded.get(service+"/"+name);
        if (result.truncated()) throw new Insufficient("QUERY_TRUNCATED");
        var expectedLabels=new TreeMap<>(labels);
        expectedLabels.put("otel_attribute_keys",OtlpAttributeIdentity.digest(labels.keySet()));
        expectedLabels.put("otel_metric_type",kind==MetricKind.COUNTER?"sum":"gauge");
        expectedLabels.put("otel_source_unit",unit);
        expectedLabels.put("otel_scope_name","rcagent.mock");
        expectedLabels.put("otel_scope_version","v0");
        var selected=result.series().stream().filter(series -> series.identity().service().equals(service)
            && series.identity().instance().equals(service+":"+scope.epoch()) && series.identity().name().equals(name)
            && series.identity().kind()==kind && series.identity().unit().equals(unit) && series.identity().labels().equals(expectedLabels)).toList();
        if (selected.size()!=1) throw new Insufficient("MISSING_OR_AMBIGUOUS_SERIES");
        var points=new TreeMap<Instant,Double>();
        for (var point:selected.getFirst().points()) {
            if (point.timestamp().isBefore(scope.start()) || !point.timestamp().isBefore(scope.end()) || point.partial()
                || point.sampleCount()!=1 || !Double.isFinite(point.value())) throw new Insufficient("INVALID_SAMPLE");
            var old=points.putIfAbsent(point.timestamp(),point.value());
            if (old!=null && Double.compare(old,point.value())!=0) throw new Insufficient("CONFLICTING_SAMPLE");
        }
        return points;
    }
    private static void coverage(Scope scope,NavigableSet<Instant> times) {
        long window=Duration.between(scope.start(),scope.end()).toMillis();
        if (times.size()<scope.criteria().minSamples() || Duration.between(times.first(),times.last()).toMillis()<window/2
            || Duration.between(scope.start(),times.first()).toMillis()>window/4
            || Duration.between(times.last(),scope.end()).toMillis()>window/4) throw new Insufficient("INSUFFICIENT_TEMPORAL_COVERAGE");
    }
    private static double delta(Map<Instant,Double> values,NavigableSet<Instant> times) {
        Double prior=null;
        for (var time:times) {
            double value=values.get(time);
            if (value<0 || prior!=null && value<prior) throw new Insufficient("COUNTER_RESET");
            prior=value;
        }
        return values.get(times.last())-values.get(times.first());
    }
    private static Result insufficient(String reason) { return new Result("INSUFFICIENT_DATA",reason,Map.of()); }
    private static final class Insufficient extends IllegalArgumentException { Insufficient(String reason) { super(reason); } }
}

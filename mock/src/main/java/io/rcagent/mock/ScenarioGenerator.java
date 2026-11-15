package io.rcagent.mock;

import com.google.protobuf.ByteString;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.*;
import io.opentelemetry.proto.logs.v1.*;
import io.opentelemetry.proto.metrics.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.trace.v1.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Synthetic observations, never a root-cause report or an operation on real services. */
public final class ScenarioGenerator {
    private static final InstrumentationScope SCOPE=InstrumentationScope.newBuilder().setName("rcagent.mock").setVersion("v0").build();
    private final Clock clock;
    private final Supplier<UUID> ids;
    private final UUID epoch;
    private final long startTime;
    private long requests,errors;
    private double gatewayDurationSum,ordersDurationSum;
    public ScenarioGenerator(Clock clock,Supplier<UUID> ids,ScenarioControl.State initial) {
        this.clock=clock; this.ids=ids; epoch=initial.epoch(); startTime=nanos(initial.changedAt());
    }
    public synchronized ScenarioFrame next(ScenarioControl.State state) {
        if (!epoch.equals(state.epoch())) throw new IllegalArgumentException("Source epoch changed; create a new generator");
        if (requests>=9007199254740991L) throw new IllegalStateException("Synthetic counter precision budget exhausted");
        boolean fault=state.phase()==ScenarioControl.Phase.POOL_TIMEOUT;
        Instant now=clock.instant(); long end=nanos(now), duration=fault?2700:80;
        long start=end-duration*1_000_000L;
        UUID frameId=nonzeroId(); ByteString trace=uuidBytes(frameId);
        ByteString gatewayId=spanId(),ordersId=spanId(),acquireId=spanId();
        long acquireEnd=start+(fault?2515:20)*1_000_000L;
        requests++; if (fault) errors++;
        gatewayDurationSum+=duration/1000.0; ordersDurationSum+=(duration-20)/1000.0;
        Resource gatewayResource=resource("mock-gateway"), ordersResource=resource("mock-orders");
        var gateway=span(trace,gatewayId,ByteString.EMPTY,"GET /orders/example",2,start,end,fault,state,frameId)
                .addAttributes(attribute("http.response.status_code",Integer.toString(fault?504:200))).build();
        var orders=span(trace,ordersId,gatewayId,"POST /orders",2,start+10_000_000,end-10_000_000,fault,state,frameId).build();
        var acquire=span(trace,acquireId,ordersId,"connection.acquire",1,start+15_000_000,acquireEnd,fault,state,frameId)
                .addAttributes(attribute("db.client.connection.pool.name","mock-main")).build();
        var traces=ExportTraceServiceRequest.newBuilder()
                .addResourceSpans(ResourceSpans.newBuilder().setResource(gatewayResource).addScopeSpans(ScopeSpans.newBuilder().setScope(SCOPE).addSpans(gateway)))
                .addResourceSpans(ResourceSpans.newBuilder().setResource(ordersResource).addScopeSpans(ScopeSpans.newBuilder().setScope(SCOPE).addSpans(orders).addSpans(acquire))).build();
        var logs=ExportLogsServiceRequest.newBuilder()
                .addResourceLogs(ResourceLogs.newBuilder().setResource(gatewayResource).addScopeLogs(ScopeLogs.newBuilder().setScope(SCOPE)
                        .addLogRecords(log(trace,gatewayId,end,fault,frameId,"gateway",state,fault?"simulated gateway returned HTTP 504 waiting for mock-orders":"simulated gateway returned HTTP 200"))))
                .addResourceLogs(ResourceLogs.newBuilder().setResource(ordersResource).addScopeLogs(ScopeLogs.newBuilder().setScope(SCOPE)
                        .addLogRecords(log(trace,acquireId,acquireEnd,fault,frameId,"orders",state,fault?"simulated connection acquisition timed out after 2500 ms":"simulated connection acquired from mock-main")))).build();
        var gatewayMetrics=commonMetrics(end,gatewayDurationSum,state);
        var ordersMetrics=commonMetrics(end,ordersDurationSum,state)
                .addMetrics(gauge("db.client.connection.count","{connection}",end,fault?20:6,attribute("state","used")))
                .addMetrics(gauge("db.client.connection.count","{connection}",end,fault?0:14,attribute("state","idle")))
                .addMetrics(gauge("db.client.connection.pending_requests","1",end,fault?12:0))
                .addMetrics(gauge("db.client.connection.max","{connection}",end,20));
        var metrics=ExportMetricsServiceRequest.newBuilder()
                .addResourceMetrics(ResourceMetrics.newBuilder().setResource(gatewayResource).addScopeMetrics(gatewayMetrics))
                .addResourceMetrics(ResourceMetrics.newBuilder().setResource(ordersResource).addScopeMetrics(ordersMetrics)).build();
        return new ScenarioFrame(frameId,state,now,logs,metrics,traces);
    }
    private ScopeMetrics.Builder commonMetrics(long time,double durationSum,ScenarioControl.State state) {
        var histogram=HistogramDataPoint.newBuilder().setStartTimeUnixNano(startTime).setTimeUnixNano(time).setCount(requests).setSum(durationSum)
                .addExplicitBounds(0.1).addExplicitBounds(1).addExplicitBounds(3)
                .addBucketCounts(requests-errors).addBucketCounts(0).addBucketCounts(errors).addBucketCounts(0).addAttributes(attribute("source","mock"));
        return ScopeMetrics.newBuilder().setScope(SCOPE)
                .addMetrics(counter("http.server.request.count",time,requests))
                .addMetrics(counter("log.error.count",time,errors))
                .addMetrics(Metric.newBuilder().setName("http.server.request.duration").setUnit("s")
                        .setHistogram(Histogram.newBuilder().setAggregationTemporalityValue(2).addDataPoints(histogram)))
                .addMetrics(gauge("mock.scenario.revision","1",time,state.revision()));
    }
    private Metric counter(String name,long time,long value) {
        return Metric.newBuilder().setName(name).setUnit("1").setSum(Sum.newBuilder().setIsMonotonic(true).setAggregationTemporalityValue(2)
                .addDataPoints(NumberDataPoint.newBuilder().setStartTimeUnixNano(startTime).setTimeUnixNano(time).setAsInt(value).addAttributes(attribute("source","mock")))).build();
    }
    private Metric gauge(String name,String unit,long time,long value,KeyValue... labels) {
        var point=NumberDataPoint.newBuilder().setTimeUnixNano(time).setAsInt(value).addAttributes(attribute("source","mock"));
        for (var label:labels) point.addAttributes(label);
        return Metric.newBuilder().setName(name).setUnit(unit).setGauge(Gauge.newBuilder().addDataPoints(point)).build();
    }
    private Span.Builder span(ByteString trace,ByteString id,ByteString parent,String name,int kind,long start,long end,boolean fault,ScenarioControl.State state,UUID frame) {
        return Span.newBuilder().setTraceId(trace).setSpanId(id).setParentSpanId(parent).setName(name).setKindValue(kind)
                .setStartTimeUnixNano(start).setEndTimeUnixNano(end).setFlags(1)
                .setStatus(Status.newBuilder().setCodeValue(fault?2:1).setMessage(fault?"simulated timeout":""))
                .addAttributes(attribute("rcagent.source","mock")).addAttributes(attribute("mock.epoch",epoch.toString()))
                .addAttributes(attribute("mock.revision",Long.toString(state.revision()))).addAttributes(attribute("mock.frame_id",frame.toString()));
    }
    private LogRecord log(ByteString trace,ByteString span,long time,boolean fault,UUID frame,String service,ScenarioControl.State state,String message) {
        UUID event=UUID.nameUUIDFromBytes((frame+":"+service).getBytes(StandardCharsets.UTF_8));
        return LogRecord.newBuilder().setTimeUnixNano(time).setObservedTimeUnixNano(time).setSeverityNumberValue(fault?17:9).setSeverityText(fault?"ERROR":"INFO")
                .setTraceId(trace).setSpanId(span).setFlags(1).setBody(AnyValue.newBuilder().setStringValue(message))
                .addAttributes(attribute("rcagent.source","mock")).addAttributes(attribute("rcagent.event_id",event.toString()))
                .addAttributes(attribute("mock.epoch",epoch.toString())).addAttributes(attribute("mock.revision",Long.toString(state.revision()))).build();
    }
    private Resource resource(String service) {
        return Resource.newBuilder().addAttributes(attribute("service.name",service)).addAttributes(attribute("service.instance.id",service+":"+epoch))
                .addAttributes(attribute("rcagent.source","mock")).build();
    }
    private static KeyValue attribute(String key,String value) { return KeyValue.newBuilder().setKey(key).setValue(AnyValue.newBuilder().setStringValue(value)).build(); }
    private UUID nonzeroId() { UUID id=Objects.requireNonNull(ids.get()); if (id.equals(new UUID(0,0))) throw new IllegalStateException("Zero source identifier"); return id; }
    private ByteString spanId() {
        long value=nonzeroId().getLeastSignificantBits();
        if (value==0) throw new IllegalStateException("Zero Span identifier");
        return ByteString.copyFrom(ByteBuffer.allocate(8).putLong(value).array());
    }
    private static ByteString uuidBytes(UUID id) { return ByteString.copyFrom(ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array()); }
    private static long nanos(Instant time) { return Math.addExact(Math.multiplyExact(time.getEpochSecond(),1_000_000_000L),time.getNano()); }
}

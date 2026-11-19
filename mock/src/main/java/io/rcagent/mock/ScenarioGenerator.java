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
    private long requests,errors,slowRequests;
    private double gatewayDurationSum,ordersDurationSum;
    public ScenarioGenerator(Clock clock,Supplier<UUID> ids,ScenarioControl.State initial) {
        this.clock=clock; this.ids=ids; epoch=initial.epoch(); startTime=nanos(initial.changedAt());
    }
    public synchronized ScenarioFrame next(ScenarioControl.State state) {
        if (!epoch.equals(state.epoch())) throw new IllegalArgumentException("Source epoch changed; create a new generator");
        if (requests>=9007199254740991L) throw new IllegalStateException("Synthetic counter precision budget exhausted");
        boolean pool=state.phase()==ScenarioControl.Phase.POOL_TIMEOUT;
        boolean downstream=state.phase()==ScenarioControl.Phase.DOWNSTREAM_SLOW_CASCADE;
        boolean deploy=state.phase()==ScenarioControl.Phase.ERROR_SPIKE_BAD_DEPLOY;
        boolean cpu=state.phase()==ScenarioControl.Phase.CPU_THROTTLE_PRESSURE;
        boolean fault=pool || downstream || deploy || cpu;
        boolean slow=pool || downstream || cpu;
        Instant now=clock.instant(); long end=nanos(now), duration=slow?2700:80;
        long start=end-duration*1_000_000L;
        UUID frameId=nonzeroId(); ByteString trace=uuidBytes(frameId);
        ByteString gatewayId=spanId(),ordersId=spanId(),acquireId=spanId();
        long acquireEnd=start+(pool || downstream || cpu?2515:20)*1_000_000L;
        requests++; if (fault) errors++; if(slow) slowRequests++;
        gatewayDurationSum+=duration/1000.0; ordersDurationSum+=(duration-20)/1000.0;
        Resource gatewayResource=resource("mock-gateway"), ordersResource=resource("mock-orders");
        var gateway=span(trace,gatewayId,ByteString.EMPTY,"GET /orders/example",2,start,end,fault,state,frameId)
                .addAttributes(attribute("http.response.status_code",Integer.toString(deploy?500:fault?504:200))).build();
        var orders=span(trace,ordersId,gatewayId,"POST /orders",2,start+10_000_000,end-10_000_000,fault,state,frameId).build();
        var acquire=span(trace,acquireId,ordersId,downstream?"HTTP mock-inventory":cpu?"compute.order":deploy?"deserialize.order":"connection.acquire",1,start+15_000_000,acquireEnd,fault,state,frameId)
                .addAttributes(attribute("db.client.connection.pool.name","mock-main")).build();
        var traces=ExportTraceServiceRequest.newBuilder()
                .addResourceSpans(ResourceSpans.newBuilder().setResource(gatewayResource).addScopeSpans(ScopeSpans.newBuilder().setScope(SCOPE).addSpans(gateway)))
                .addResourceSpans(ResourceSpans.newBuilder().setResource(ordersResource).addScopeSpans(ScopeSpans.newBuilder().setScope(SCOPE).addSpans(orders).addSpans(acquire))).build();
        var logs=ExportLogsServiceRequest.newBuilder()
                .addResourceLogs(ResourceLogs.newBuilder().setResource(gatewayResource).addScopeLogs(ScopeLogs.newBuilder().setScope(SCOPE)
                        .addLogRecords(log(trace,gatewayId,end,fault,frameId,"gateway",state,deploy?"gateway received HTTP 500 from mock-orders on POST /orders":fault?"gateway received HTTP 504 waiting for mock-orders on POST /orders":"gateway completed GET /orders/example with HTTP 200"))))
                .addResourceLogs(ResourceLogs.newBuilder().setResource(ordersResource).addScopeLogs(ScopeLogs.newBuilder().setScope(SCOPE)
                        .addLogRecords(log(trace,acquireId,acquireEnd,fault,frameId,"orders",state,slow?"POST /orders exceeded 2500ms processing deadline":deploy?"POST /orders failed with HTTP 500 during order payload processing":state.phase()==ScenarioControl.Phase.HEALTHY_NOISE_TRAFFIC?"routine health probe and cache refresh completed with HTTP 200":"POST /orders completed with HTTP 200")))).build();
        var gatewayMetrics=commonMetrics(end,gatewayDurationSum,state);
        var ordersMetrics=commonMetrics(end,ordersDurationSum,state)
                .addMetrics(gauge("db.client.connection.count","{connection}",end,pool?20:6,attribute("state","used")))
                .addMetrics(gauge("db.client.connection.count","{connection}",end,pool?0:14,attribute("state","idle")))
                .addMetrics(gauge("db.client.connection.pending_requests","1",end,pool?12:0))
                .addMetrics(gauge("db.client.connection.max","{connection}",end,20));
        ordersMetrics.addMetrics(gauge("mock.cpu.utilization","%",end,cpu?98:20))
                .addMetrics(gauge("mock.cpu.throttled","1",end,cpu?1:0))
                .addMetrics(gauge("mock.downstream.duration","ms",end,downstream?2500:15))
                .addMetrics(gauge("mock.deployment.version","1",end,deploy?2:1))
                .addMetrics(gauge("mock.release.error_ratio","%",end,0,attribute("version","v1")))
                .addMetrics(gauge("mock.release.error_ratio","%",end,deploy?100:0,attribute("version","v2")));
        var metrics=ExportMetricsServiceRequest.newBuilder()
                .addResourceMetrics(ResourceMetrics.newBuilder().setResource(gatewayResource).addScopeMetrics(gatewayMetrics))
                .addResourceMetrics(ResourceMetrics.newBuilder().setResource(ordersResource).addScopeMetrics(ordersMetrics))
                .addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource("mock-source-runtime")).addScopeMetrics(runtimeMetrics(end))).build();
        return new ScenarioFrame(frameId,state,now,logs,metrics,traces);
    }
    private ScopeMetrics.Builder runtimeMetrics(long time) {
        var memory=java.lang.management.ManagementFactory.getMemoryMXBean();
        var threads=java.lang.management.ManagementFactory.getThreadMXBean();
        var metrics=ScopeMetrics.newBuilder().setScope(SCOPE)
                .addMetrics(runtimeGauge("jvm.memory.heap.used","By",time,memory.getHeapMemoryUsage().getUsed()))
                .addMetrics(runtimeGauge("jvm.thread.count","1",time,threads.getThreadCount()));
        var os=java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        if(os instanceof com.sun.management.OperatingSystemMXBean process) {
            double load=process.getProcessCpuLoad();
            if(load>=0 && Double.isFinite(load)) metrics.addMetrics(runtimeGauge("process.cpu.utilization","1",time,load));
        }
        return metrics;
    }
    private Metric runtimeGauge(String name,String unit,long time,double value) {
        return Metric.newBuilder().setName(name).setUnit(unit).setGauge(Gauge.newBuilder().addDataPoints(
                NumberDataPoint.newBuilder().setTimeUnixNano(time).setAsDouble(value).addAttributes(attribute("source","jvm")))).build();
    }
    private ScopeMetrics.Builder commonMetrics(long time,double durationSum,ScenarioControl.State state) {
        var histogram=HistogramDataPoint.newBuilder().setStartTimeUnixNano(startTime).setTimeUnixNano(time).setCount(requests).setSum(durationSum)
                .addExplicitBounds(0.1).addExplicitBounds(1).addExplicitBounds(3)
                .addBucketCounts(requests-slowRequests).addBucketCounts(0).addBucketCounts(slowRequests).addBucketCounts(0).addAttributes(attribute("source","mock"));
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
                .setStatus(Status.newBuilder().setCodeValue(fault?2:1).setMessage(fault?(state.phase()==ScenarioControl.Phase.ERROR_SPIKE_BAD_DEPLOY?"simulated schema mismatch":"simulated timeout"):""))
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

package io.rcagent.remediation;

import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.InstrumentationScope;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.metrics.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import java.time.Instant;
import java.util.*;

/**
 * Test-local OTLP metric frames shaped like an external simulator's output (resource identity, scope, units, labels).
 * The backend tests never compile or reference the standalone mock module.
 */
public final class RecoveryFrames {
    private static final InstrumentationScope SCOPE = InstrumentationScope.newBuilder().setName("rcagent.mock").setVersion("v0").build();

    private RecoveryFrames() {}

    /** One encoded export request per frame, ten seconds apart; counters are cumulative and start at 1. */
    public static List<byte[]> series(UUID epoch, long revision, Instant start, int frames, boolean poolFault) {
        var result = new ArrayList<byte[]>();
        for (int i = 0; i < frames; i++) {
            long time = nanos(start.plusSeconds(i * 10L));
            long requests = i + 1L;
            long errors = poolFault ? requests : 0;
            var gateway = common(revision, time, requests, errors);
            var orders = common(revision, time, requests, errors)
                    .addMetrics(gauge("db.client.connection.count", "{connection}", time, poolFault ? 20 : 6, attr("state", "used")))
                    .addMetrics(gauge("db.client.connection.count", "{connection}", time, poolFault ? 0 : 14, attr("state", "idle")))
                    .addMetrics(gauge("db.client.connection.pending_requests", "1", time, poolFault ? 12 : 0))
                    .addMetrics(gauge("db.client.connection.max", "{connection}", time, 20));
            result.add(ExportMetricsServiceRequest.newBuilder()
                    .addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource("mock-gateway", epoch)).addScopeMetrics(gateway))
                    .addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource("mock-orders", epoch)).addScopeMetrics(orders))
                    .build().toByteArray());
        }
        return result;
    }

    private static ScopeMetrics.Builder common(long revision, long time, long requests, long errors) {
        return ScopeMetrics.newBuilder().setScope(SCOPE)
                .addMetrics(counter("http.server.request.count", time, requests))
                .addMetrics(counter("log.error.count", time, errors))
                .addMetrics(gauge("mock.scenario.revision", "1", time, revision));
    }

    private static Metric counter(String name, long time, long value) {
        return Metric.newBuilder().setName(name).setUnit("1").setSum(Sum.newBuilder().setIsMonotonic(true).setAggregationTemporalityValue(2)
                .addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(time).setAsInt(value).addAttributes(attr("source", "mock")))).build();
    }

    private static Metric gauge(String name, String unit, long time, long value, KeyValue... labels) {
        var point = NumberDataPoint.newBuilder().setTimeUnixNano(time).setAsInt(value).addAttributes(attr("source", "mock"));
        for (var label : labels) point.addAttributes(label);
        return Metric.newBuilder().setName(name).setUnit(unit).setGauge(Gauge.newBuilder().addDataPoints(point)).build();
    }

    private static Resource resource(String service, UUID epoch) {
        return Resource.newBuilder().addAttributes(attr("service.name", service)).addAttributes(attr("service.instance.id", service + ":" + epoch)).build();
    }

    private static KeyValue attr(String key, String value) {
        return KeyValue.newBuilder().setKey(key).setValue(AnyValue.newBuilder().setStringValue(value)).build();
    }

    private static long nanos(Instant time) { return time.getEpochSecond() * 1_000_000_000L + time.getNano(); }
}

package io.rcagent.mock;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.*;

class ScenarioGeneratorTest {
    private final Clock clock=Clock.fixed(Instant.parse("2026-01-01T00:00:10Z"),ZoneOffset.UTC);
    private final UUID epoch=new UUID(0,100);
    private final ScenarioControl control=new ScenarioControl(clock,epoch);
    private final AtomicLong ids=new AtomicLong(1);
    private final ScenarioGenerator generator=new ScenarioGenerator(clock,() -> new UUID(0,ids.getAndIncrement()),control.snapshot());
    @Test void normalFrameContainsLinkedSpansAndNoInventedFault() {
        var frame=generator.next(control.snapshot());
        var gateway=frame.traces().getResourceSpans(0).getScopeSpans(0).getSpans(0);
        var orders=frame.traces().getResourceSpans(1).getScopeSpans(0).getSpans(0);
        var acquire=frame.traces().getResourceSpans(1).getScopeSpans(0).getSpans(1);
        assertThat(orders.getParentSpanId()).isEqualTo(gateway.getSpanId()); assertThat(acquire.getParentSpanId()).isEqualTo(orders.getSpanId());
        assertThat(orders.getTraceId()).isEqualTo(gateway.getTraceId());
        assertThat(frame.logs().getResourceLogs(0).getScopeLogs(0).getLogRecords(0).getTraceId()).isEqualTo(gateway.getTraceId());
        assertThat(gateway.getStatus().getCodeValue()).isEqualTo(1);
        assertThat(frame.logs().toString()).doesNotContain("504");
        assertThat(frame.logs().toString()).contains("mock-gateway");
    }
    @Test void timeoutStageGeneratesAmbiguousSurfaceLogsDifferentiatedByTracesAndMetrics() {
        control.change(new ScenarioControl.Change(UUID.randomUUID(),epoch,0L,ScenarioControl.Phase.POOL_TIMEOUT));
        var poolFrame=generator.next(control.snapshot());
        assertThat(poolFrame.logs().toString()).contains("504", "exceeded 2500ms processing deadline");
        assertThat(poolFrame.logs().toString()).doesNotContain("root cause", "connection leak", "connection acquisition timed out");
        var acquire=poolFrame.traces().getResourceSpans(1).getScopeSpans(0).getSpans(1);
        assertThat(acquire.getName()).isEqualTo("connection.acquire");
        assertThat(acquire.getStatus().getCodeValue()).isEqualTo(2);
        assertThat(acquire.getEndTimeUnixNano()-acquire.getStartTimeUnixNano()).isEqualTo(2_500_000_000L);

        control.change(new ScenarioControl.Change(UUID.randomUUID(),epoch,1L,ScenarioControl.Phase.DOWNSTREAM_SLOW_CASCADE));
        var downstreamFrame=generator.next(control.snapshot());
        // Same-symptom different-cause: gateway and orders logs match POOL_TIMEOUT, but span name & metrics diverge.
        assertThat(downstreamFrame.logs().getResourceLogs(1).getScopeLogs(0).getLogRecords(0).getBody().getStringValue())
                .isEqualTo(poolFrame.logs().getResourceLogs(1).getScopeLogs(0).getLogRecords(0).getBody().getStringValue());
        assertThat(downstreamFrame.traces().getResourceSpans(1).getScopeSpans(0).getSpans(1).getName()).isEqualTo("HTTP mock-inventory");
    }
    @Test void everyPhaseHasDistinctTraceOrMetricSignalsAndCanRestoreNormally() {
        var signatures=new java.util.HashSet<String>();
        for(var phase:ScenarioControl.Phase.values()) {
            var before=control.snapshot();
            control.change(new ScenarioControl.Change(UUID.randomUUID(),epoch,before.revision(),phase));
            var frame=generator.next(control.snapshot());
            String message=frame.logs().getResourceLogs(1).getScopeLogs(0).getLogRecords(0).getBody().getStringValue();
            String spanName=frame.traces().getResourceSpans(1).getScopeSpans(0).getSpans(1).getName();
            assertThat(signatures.add(message + "|" + spanName)).isTrue();
            var runtime=frame.metrics().getResourceMetrics(2).getScopeMetrics(0).getMetricsList();
            assertThat(runtime).extracting(m -> m.getName()).contains("jvm.memory.heap.used","jvm.thread.count");
            assertThat(runtime).allMatch(m -> m.getGauge().getDataPoints(0).getAsDouble()>=0);
            if(phase==ScenarioControl.Phase.HEALTHY_NOISE_TRAFFIC)
                assertThat(frame.logs().getResourceLogs(1).getScopeLogs(0).getLogRecords(0).getSeverityText()).isEqualTo("INFO");
            before=control.snapshot();
            control.change(new ScenarioControl.Change(UUID.randomUUID(),epoch,before.revision(),ScenarioControl.Phase.NORMAL));
            assertThat(control.snapshot().phase()).isEqualTo(ScenarioControl.Phase.NORMAL);
        }
    }
    @Test void cumulativeCountersSurvivePhaseChangesAndFramesStayImmutable() {
        var normal=generator.next(control.snapshot()); byte[] before=normal.metrics().toByteArray();
        control.change(new ScenarioControl.Change(UUID.randomUUID(),epoch,0L,ScenarioControl.Phase.POOL_TIMEOUT));
        var fault=generator.next(control.snapshot());
        var metrics=fault.metrics().getResourceMetrics(0).getScopeMetrics(0).getMetricsList();
        assertThat(metrics.stream().filter(metric -> metric.getName().equals("http.server.request.count")).findFirst().orElseThrow().getSum().getDataPoints(0).getAsInt()).isEqualTo(2);
        assertThat(metrics.stream().filter(metric -> metric.getName().equals("log.error.count")).findFirst().orElseThrow().getSum().getDataPoints(0).getAsInt()).isEqualTo(1);
        assertThat(normal.metrics().toByteArray()).isEqualTo(before); assertThat(fault.frameId()).isNotEqualTo(normal.frameId());
    }
}

package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogQueries;
import io.rcagent.telemetry.logs.LogQuery;
import io.rcagent.telemetry.logs.LogStore;
import io.rcagent.telemetry.metrics.MetricIdentity;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricObservation;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricStore;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SignalCorrelationTest {
    private static final Instant START=Instant.parse("2026-01-01T00:00:00Z");
    private static final String TRACE="00000000000000000000000000000001";
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void traceLinksTakePriorityWhileTimeContextAndZeroMetricsRemainDistinct() {
        var logs=mock(LogStore.class); var metrics=mock(MetricStore.class);
        var linked=log(TRACE); var unlinked=log(null); var invalid=log("0".repeat(32));
        when(logs.query(any())).thenAnswer(call -> ((LogQuery)call.getArgument(0)).traceId()==null?List.of(linked,unlinked,invalid):List.of(linked));
        when(metrics.query(any())).thenReturn(List.of(new MetricObservation(START,new MetricIdentity("orders","one","active",MetricKind.GAUGE,"1",Map.of()),0,1)));
        var result=service(logs,metrics).query(new CorrelationQuery("orders","one",TRACE,START,START.plusSeconds(60),"active",MetricKind.GAUGE));
        assertThat(result.linkedLogs().method()).isEqualTo("TRACE_ID");
        assertThat(result.linkedLogs().page().rows()).containsExactly(linked);
        assertThat(result.timeContext()).extracting(SignalCorrelation.ContextLog::relation).containsExactly("TRACE_ID","UNLINKED","INVALID_TRACE_ID");
        assertThat(result.metrics().method()).isEqualTo("SERVICE_INSTANCE_TIME");
        assertThat(result.metrics().result().series().getFirst().points().getFirst().value()).isZero();
        verify(metrics).query(argThat(query -> query.start().equals(START) && query.end().equals(START.plusSeconds(60)) && query.instance().equals("one")));
    }
    @Test void absentIdentifiersDoNotCreateAssociationsOrFakeEmptyMetrics() {
        var logs=mock(LogStore.class); var metrics=mock(MetricStore.class);
        when(logs.query(any())).thenReturn(List.of());
        var result=service(logs,metrics).query(new CorrelationQuery("orders",null,null,START,START.plusSeconds(60),null,MetricKind.GAUGE));
        assertThat(result.linkedLogs().state()).isEqualTo("NOT_REQUESTED");
        assertThat(result.metrics().state()).isEqualTo("NOT_REQUESTED");
        assertThat(result.timeContextState()).isEqualTo("NO_DATA");
        verifyNoInteractions(metrics);
    }
    @Test void suppliedNonCanonicalTraceIdsFailRatherThanReturningUnlinkedContext() {
        var logs = mock(LogStore.class); var metrics = mock(MetricStore.class);
        var correlation = service(logs, metrics);
        for (String id : List.of("", "00000000000000000000000000000000", "ABCDEF0123456789ABCDEF0123456789AB", "abc", "g123456789abcdef0123456789abcdef"))
            assertThatThrownBy(() -> correlation.query(new CorrelationQuery("orders", null, id, START, START.plusSeconds(60), null, MetricKind.GAUGE)))
                .isInstanceOf(io.rcagent.common.BusinessException.class).extracting("code").isEqualTo("INVALID_QUERY");
        verifyNoInteractions(logs, metrics);
    }
    @Test void invalidOrSubMillisecondWindowsFailBeforeAnySignalRead() {
        var logs=mock(LogStore.class); var metrics=mock(MetricStore.class);
        var correlation=service(logs,metrics);
        assertThatThrownBy(() -> correlation.query(new CorrelationQuery("orders",null,null,START,START,null,MetricKind.GAUGE)))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThatThrownBy(() -> correlation.query(new CorrelationQuery("orders",null,null,START.plusNanos(1),START.plusSeconds(60),null,MetricKind.GAUGE)))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        verifyNoInteractions(logs,metrics);
    }
    private SignalCorrelation service(LogStore logs,MetricStore metrics) {
        var validator=validators.getValidator();
        return new SignalCorrelation(new LogQueries(logs,validator),new MetricQueries(metrics,validator),validator);
    }
    private LogEntry log(String trace) { return new LogEntry(UUID.randomUUID(),START,"orders","one","INFO","observed",trace,null); }
}

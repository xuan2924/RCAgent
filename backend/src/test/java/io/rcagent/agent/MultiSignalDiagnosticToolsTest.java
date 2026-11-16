package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MultiSignalDiagnosticToolsTest {
    private final LogDiagnosticTools logs = mock(LogDiagnosticTools.class);
    private final MetricQueries metrics = mock(MetricQueries.class);
    private final TraceQueries traces = mock(TraceQueries.class);
    private final ServiceTopology topology = mock(ServiceTopology.class);
    private final ReadinessChecks readiness = mock(ReadinessChecks.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final MultiSignalDiagnosticTools tools = new MultiSignalDiagnosticTools(logs, metrics, traces, topology, readiness, json);
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z"), end = start.plusSeconds(60);
    private final TaskView task = new TaskView(UUID.randomUUID(), "timeout", "orders", start, end, "RUNNING", "admin", start, null);
    @BeforeEach void ready() throws Exception {
        when(readiness.await(any(), any(), any())).thenAnswer(call -> new DataReadiness.Result(DataReadiness.State.INSUFFICIENT_DATA,
            call.getArgument(0), 3, 2000, Map.of(DataReadiness.Signal.METRICS, DataReadiness.Availability.NOT_OBSERVED)));
    }
    @Test void modelCanChooseMetricFirstAndEmptyResultsRemainInsufficient() throws Exception {
        when(metrics.query(any())).thenReturn(new MetricQueries.Result(List.of(), false, "NO_DATA", start, end, MetricAggregation.RAW, 60));
        var result = tools.execute(task, new DiagnosticModel.Call("1", "query_metrics", "{\"name\":\"pool.wait\",\"kind\":\"GAUGE\"}"), () -> {});
        assertThat(result.hasObservations()).isFalse(); assertThat(result.services()).isEmpty();
        var content = json.readTree(result.content());
        assertThat(content.path("readiness").asText()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(content.path("observations").path("state").asText()).isEqualTo("NO_DATA");
        assertThat(content.path("navigation").path("query").path("metricName").asText()).isEqualTo("pool.wait");
        verify(metrics).query(new MetricQuery("orders", "pool.wait", MetricKind.GAUGE, null, start, end, MetricAggregation.RAW, 60, 100));
        verifyNoInteractions(logs, traces, topology);
    }
    @Test void toolCannotExpandServiceOrTimeScope() {
        assertThatThrownBy(() -> tools.execute(task, new DiagnosticModel.Call("1", "query_metrics",
            "{\"name\":\"pool.wait\",\"kind\":\"GAUGE\",\"service\":\"payments\"}"), () -> {}))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("AGENT_TOOL_INVALID");
        verifyNoInteractions(metrics, traces, topology, readiness);
    }
    @Test void traceSearchPreservesSamplingMetadataAndKnownTraceReferences() throws Exception {
        String id = "0123456789abcdef0123456789abcdef";
        when(traces.search(any())).thenReturn(new TraceQueries.SearchResult(List.of(new TraceMatch(id, start, end, 1, 1)), false, "READY", start, end, "CLICKHOUSE"));
        var result = tools.execute(task, new DiagnosticModel.Call("1", "search_traces", "{}"), () -> {});
        assertThat(result.traceIds()).containsExactly(id); assertThat(result.services()).containsExactly("orders");
        var content = json.readTree(result.content());
        assertThat(content.path("observations").has("traceCoverage")).isTrue();
        assertThat(content.path("consistency").asText()).isEqualTo("INDEPENDENT_QUERIES");
    }
    @Test void tracePreservesMissingParentsAndRedactsAttributeCredentials() throws Exception {
        String id = "0123456789abcdef0123456789abcdef";
        var span = new TraceSpan(id, "0123456789abcdef", "1111111111111111", "orders", "instance1", "query",
            SpanKind.SERVER, start, end, SpanStatus.ERROR, "timeout", Map.of("password", "sensitive-attribute"));
        when(traces.trace(any())).thenReturn(new TraceView(id, "READY", "INCOMPLETE",
            List.of(new TraceView.Node(span, List.of(), 0, 0, 60000, List.of("MISSING_PARENT"))),
            List.of("1111111111111111"), List.of("MISSING_PARENT"), false, start, end, "CLICKHOUSE"));
        var result = tools.execute(task, new DiagnosticModel.Call("1", "get_trace", "{\"traceId\":\"" + id + "\"}"), () -> {});
        assertThat(result.content()).contains("MISSING_PARENT", "INCOMPLETE", "[REDACTED]").doesNotContain("sensitive-attribute");
        assertThat(result.traceIds()).containsExactly(id); assertThat(result.services()).containsExactly("orders");
        assertThat(json.readTree(result.content()).path("navigation").path("query").path("traceId").asText()).isEqualTo(id);
    }
    @Test void unrelatedTraceCannotBecomeTaskEvidence() {
        String id = "0123456789abcdef0123456789abcdef";
        var span = new TraceSpan(id, "0123456789abcdef", null, "payments", "instance1", "query",
            SpanKind.SERVER, start, end, SpanStatus.OK, "", Map.of());
        when(traces.trace(any())).thenReturn(new TraceView(id, "READY", "UNKNOWN",
            List.of(new TraceView.Node(span, List.of(), 0, 0, 60000, List.of())), List.of(), List.of(), false, start, end, "CLICKHOUSE"));
        assertThatThrownBy(() -> tools.execute(task, new DiagnosticModel.Call("1", "get_trace", "{\"traceId\":\"" + id + "\"}"), () -> {}))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("AGENT_SCOPE_DENIED");
    }
    @Test void cancellationBetweenTopologyQueriesStopsSpanFetch() {
        var store = mock(SpanStore.class);
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        when(traces.search(any())).thenAnswer(call -> {
            cancelled.set(true);
            return new TraceQueries.SearchResult(List.of(new TraceMatch("0123456789abcdef0123456789abcdef", start, end, 1, 0)), false, "READY", start, end, "CLICKHOUSE");
        });
        assertThatThrownBy(() -> new ServiceTopology(traces, store).query("orders", null, start, end, () -> {
            if (cancelled.get()) throw new BusinessException("LEASE_LOST", "cancelled", org.springframework.http.HttpStatus.CONFLICT);
        })).isInstanceOf(BusinessException.class);
        verifyNoInteractions(store);
    }
    @Test void cancellationBeforeTopologyStopsBothOfItsUnderlyingQueries() {
        var store = mock(SpanStore.class);
        var realTopology = new ServiceTopology(traces, store);
        assertThatThrownBy(() -> realTopology.query("orders", null, start, end, () -> { throw new BusinessException("LEASE_LOST", "cancelled", org.springframework.http.HttpStatus.CONFLICT); }))
            .isInstanceOf(BusinessException.class);
        verifyNoInteractions(traces, store);
    }
}

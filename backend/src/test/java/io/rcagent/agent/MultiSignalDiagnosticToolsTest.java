package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.MultiSignalDiagnosticTools;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.ingest.InMemoryIngestionWatermark;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.signals.ObservationDiscovery;
import io.rcagent.telemetry.signals.ServiceTopology;
import io.rcagent.telemetry.traces.SpanKind;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.SpanStore;
import io.rcagent.telemetry.traces.TraceMatch;
import io.rcagent.telemetry.traces.TraceQueries;
import io.rcagent.telemetry.traces.TraceSpan;
import io.rcagent.telemetry.traces.TraceView;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class MultiSignalDiagnosticToolsTest {
    private final MetricQueries metrics = mock(MetricQueries.class);
    private final TraceQueries traces = mock(TraceQueries.class);
    private final ServiceTopology topology = mock(ServiceTopology.class);
    private final IngestionWatermark watermark = new InMemoryIngestionWatermark();
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final MultiSignalDiagnosticTools tools =
            new MultiSignalDiagnosticTools(metrics, traces, topology, watermark, json);
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z"),
            end = start.plusSeconds(60);
    private final TaskView task =
            new TaskView(
                    UUID.randomUUID(),
                    "timeout",
                    "orders",
                    start,
                    end,
                    "RUNNING",
                    "admin",
                    start,
                    null);

    @Test
    void metricDiscoveryUsesTaskWindowWithoutInventingReadinessSelection() throws Exception {
        var discovery = mock(ObservationDiscovery.class);
        when(discovery.metrics("orders", start, end))
                .thenReturn(
                        new ObservationDiscovery.MetricsResult(
                                List.of(
                                        new ObservationDiscovery.MetricDescriptor(
                                                "latency",
                                                MetricKind.GAUGE,
                                                "ms",
                                                List.of("zone"),
                                                false)),
                                false,
                                start,
                                end));
        var adapter =
                new MultiSignalDiagnosticTools(
                        metrics, traces, topology, watermark, json, discovery);
        var result =
                adapter.execute(
                        task, new DiagnosticModel.Call("list", "list_metrics", "{}"), () -> {});
        assertThat(result.source()).isEqualTo("CLICKHOUSE_LIST_METRICS");
        assertThat(result.hasObservations()).isFalse();
        assertThat(result.content()).contains("latency", "GAUGE", "ms");
        assertThat(
                        json.readTree(result.content())
                                .path("navigation")
                                .path("query")
                                .path("service")
                                .asText())
                .isEqualTo("orders");
        verify(discovery).metrics("orders", start, end);
        var evidence = UUID.randomUUID();
        var report = new DiagnosticReport(
                DiagnosticReport.Verdict.CANDIDATES,
                "误用指标目录当证据",
                List.of(),
                List.of(new DiagnosticReport.Hypothesis("CPU饱和", List.of(evidence))),
                List.of(),
                List.of(),
                List.of(),
                List.of());
        assertThatThrownBy(() -> report.validate(Map.of(evidence, result.hasObservations()), result.services(), Map.of()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_SUPPORT_MISSING");
    }

    @Test
    void metricToolsSupportInstanceLabelAndSubWindowDrillDownWithinTaskBounds() throws Exception {
        var subStart = start.plusSeconds(10);
        var subEnd = start.plusSeconds(40);
        when(metrics.query(any()))
                .thenReturn(
                        new MetricQueries.Result(
                                List.of(),
                                false,
                                "NO_DATA",
                                subStart,
                                subEnd,
                                MetricAggregation.RAW,
                                60));
        tools.execute(
                task,
                new DiagnosticModel.Call(
                        "drill",
                        "query_metrics",
                        "{\"name\":\"db.client.connection.count\",\"kind\":\"GAUGE\",\"instance\":\"orders-1\","
                                + "\"labelKey\":\"state\",\"labelValue\":\"used\",\"start\":\""
                                + subStart + "\",\"end\":\"" + subEnd + "\"}"),
                () -> {});
        verify(metrics)
                .query(
                        new MetricQuery(
                                "orders",
                                "db.client.connection.count",
                                MetricKind.GAUGE,
                                "orders-1",
                                subStart,
                                subEnd,
                                MetricAggregation.RAW,
                                60,
                                100,
                                "state",
                                "used"));
        // Sub-window expanding outside task window is rejected.
        assertThatThrownBy(
                        () ->
                                tools.execute(
                                        task,
                                        new DiagnosticModel.Call(
                                                "oob",
                                                "query_metrics",
                                                "{\"name\":\"db.client.connection.count\",\"kind\":\"GAUGE\",\"start\":\""
                                                        + start.minusSeconds(1) + "\"}"),
                                        () -> {}))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_TOOL_INVALID");
    }

    @Test
    void metricWindowStatisticsRetainTailBeyondModelExcerpt() throws Exception {
        var points = java.util.stream.IntStream.range(0, 32).mapToObj(i ->
                new MetricQueries.Point(start.plusSeconds(i), i == 30 ? -4 : i, 1, false)).toList();
        when(metrics.query(any())).thenReturn(new MetricQueries.Result(List.of(new MetricQueries.Series(null, points)),
                false, "READY", start, end, MetricAggregation.RAW, 60));
        var result = tools.execute(task, new DiagnosticModel.Call("c", "query_metrics", "{\"name\":\"pool\",\"kind\":\"GAUGE\"}"), () -> {});
        var series = json.readTree(result.content()).at("/observations/series/0");
        assertThat(series.path("totalPoints").asInt()).isEqualTo(32);
        assertThat(series.path("pointsTruncated").asBoolean()).isTrue();
        assertThat(series.path("points").size()).isEqualTo(30);
        assertThat(series.path("windowLatest").asDouble()).isEqualTo(31);
        assertThat(series.path("windowMax").asDouble()).isEqualTo(31);
        assertThat(series.path("windowMin").asDouble()).isEqualTo(-4);
    }

    @Test
    void modelCanChooseMetricFirstAndEmptyResultsRemainInsufficient() throws Exception {
        when(metrics.query(any()))
                .thenReturn(
                        new MetricQueries.Result(
                                List.of(),
                                false,
                                "NO_DATA",
                                start,
                                end,
                                MetricAggregation.RAW,
                                60));
        var result =
                tools.execute(
                        task,
                        new DiagnosticModel.Call(
                                "1",
                                "query_metrics",
                                "{\"name\":\"pool.wait\",\"kind\":\"GAUGE\"}"),
                        () -> {});
        assertThat(result.hasObservations()).isFalse();
        assertThat(result.services()).isEmpty();
        var content = json.readTree(result.content());
        assertThat(content.path("ingestion").asText()).isEqualTo("INGESTION_LAGGING");
        assertThat(content.path("observations").path("state").asText()).isEqualTo("NO_DATA");
        assertThat(content.path("navigation").path("query").path("metricName").asText())
                .isEqualTo("pool.wait");
        verify(metrics)
                .query(
                        new MetricQuery(
                                "orders",
                                "pool.wait",
                                MetricKind.GAUGE,
                                null,
                                start,
                                end,
                                MetricAggregation.RAW,
                                60,
                                100));
        verifyNoInteractions(traces, topology);
    }

    @Test
    void toolCannotExpandServiceOrTimeScope() {
        assertThatThrownBy(
                        () ->
                                tools.execute(
                                        task,
                                        new DiagnosticModel.Call(
                                                "1",
                                                "query_metrics",
                                                "{\"name\":\"pool.wait\",\"kind\":\"GAUGE\",\"service\":\"payments\"}"),
                                        () -> {}))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_TOOL_INVALID");
        verifyNoInteractions(metrics, traces, topology);
    }

    @Test
    void traceSearchPreservesSamplingMetadataAndKnownTraceReferences() throws Exception {
        String id = "0123456789abcdef0123456789abcdef";
        when(traces.search(any()))
                .thenReturn(
                        new TraceQueries.SearchResult(
                                List.of(new TraceMatch(id, start, end, 1, 1)),
                                false,
                                "READY",
                                start,
                                end,
                                "CLICKHOUSE"));
        var result =
                tools.execute(task, new DiagnosticModel.Call("1", "search_traces", "{}"), () -> {});
        assertThat(result.traceIds()).containsExactly(id);
        assertThat(result.services()).containsExactly("orders");
        var content = json.readTree(result.content());
        assertThat(content.path("observations").has("traceCoverage")).isTrue();
        assertThat(content.path("consistency").asText()).isEqualTo("INDEPENDENT_QUERIES");
    }

    @Test
    void tracePreservesMissingParentsAndRedactsAttributeCredentials() throws Exception {
        String id = "0123456789abcdef0123456789abcdef";
        var span =
                new TraceSpan(
                        id,
                        "0123456789abcdef",
                        "1111111111111111",
                        "orders",
                        "instance1",
                        "query",
                        SpanKind.SERVER,
                        start,
                        end,
                        SpanStatus.ERROR,
                        "timeout",
                        Map.of("password", "sensitive-attribute"));
        when(traces.trace(any()))
                .thenReturn(
                        new TraceView(
                                id,
                                "READY",
                                "INCOMPLETE",
                                List.of(
                                        new TraceView.Node(
                                                span,
                                                List.of(),
                                                0,
                                                0,
                                                60000,
                                                List.of("MISSING_PARENT"))),
                                List.of("1111111111111111"),
                                List.of("MISSING_PARENT"),
                                false,
                                start,
                                end,
                                "CLICKHOUSE"));
        var result =
                tools.execute(
                        task,
                        new DiagnosticModel.Call("1", "get_trace", "{\"traceId\":\"" + id + "\"}"),
                        () -> {});
        assertThat(result.content())
                .contains("MISSING_PARENT", "INCOMPLETE", "[REDACTED]")
                .doesNotContain("sensitive-attribute");
        assertThat(result.traceIds()).containsExactly(id);
        assertThat(result.services()).containsExactly("orders");
        assertThat(
                        json.readTree(result.content())
                                .path("navigation")
                                .path("query")
                                .path("traceId")
                                .asText())
                .isEqualTo(id);
    }

    @Test
    void unrelatedTraceCannotBecomeTaskEvidence() {
        String id = "0123456789abcdef0123456789abcdef";
        var span =
                new TraceSpan(
                        id,
                        "0123456789abcdef",
                        null,
                        "payments",
                        "instance1",
                        "query",
                        SpanKind.SERVER,
                        start,
                        end,
                        SpanStatus.OK,
                        "",
                        Map.of());
        when(traces.trace(any()))
                .thenReturn(
                        new TraceView(
                                id,
                                "READY",
                                "UNKNOWN",
                                List.of(
                                        new TraceView.Node(
                                                span, List.of(), 0, 0, 60000, List.of())),
                                List.of(),
                                List.of(),
                                false,
                                start,
                                end,
                                "CLICKHOUSE"));
        assertThatThrownBy(
                        () ->
                                tools.execute(
                                        task,
                                        new DiagnosticModel.Call(
                                                "1", "get_trace", "{\"traceId\":\"" + id + "\"}"),
                                        () -> {}))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_SCOPE_DENIED");
    }

    @Test
    void retainedTopologyEdgeAndIssueReferencesSurviveCandidateListTruncation() {
        var candidates =
                java.util.stream.IntStream.rangeClosed(1, 32)
                        .mapToObj(value -> String.format("%032x", value))
                        .toList();
        String edgeTrace = candidates.get(30), issueTrace = candidates.get(31);
        var graph =
                new ServiceTopology.Result(
                        List.of(new ServiceTopology.Node("orders", List.of("instance1"), 2, 1, 0)),
                        List.of(
                                new ServiceTopology.Edge(
                                        "orders",
                                        "database",
                                        1,
                                        1,
                                        List.of(
                                                new ServiceTopology.Example(
                                                        edgeTrace,
                                                        "1111111111111111",
                                                        "2222222222222222")),
                                        false)),
                        List.of(
                                new ServiceTopology.Issue(
                                        issueTrace,
                                        List.of("MISSING_PARENT"),
                                        List.of("3333333333333333"))),
                        List.of(),
                        candidates,
                        false,
                        "INCOMPLETE",
                        "READY",
                        start,
                        end,
                        "CLICKHOUSE");
        when(topology.query(eq("orders"), isNull(), eq(start), eq(end), any())).thenReturn(graph);
        var result =
                tools.execute(
                        task, new DiagnosticModel.Call("1", "query_topology", "{}"), () -> {});
        assertThat(result.traceIds()).contains(edgeTrace, issueTrace);
        assertThat(result.content()).contains("\"agentViewTruncated\":true");
        var evidence = UUID.randomUUID();
        var report =
                new DiagnosticReport(
                        DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                        "缺少因果依据",
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of("采样覆盖未知"),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(
                                new DiagnosticReport.RelatedTrace(edgeTrace, List.of(evidence)),
                                new DiagnosticReport.RelatedTrace(issueTrace, List.of(evidence))));
        assertThatCode(
                        () ->
                                report.validate(
                                        Map.of(evidence, result.hasObservations()),
                                        result.services(),
                                        Map.of(evidence, result.traceIds())))
                .doesNotThrowAnyException();
    }

    @Test
    void conflictingVariantCanAnchorTaskServiceWithoutResolvingAmbiguity() {
        String id = "0123456789abcdef0123456789abcdef";
        var canonical =
                new TraceSpan(
                        id,
                        "0123456789abcdef",
                        null,
                        "payments",
                        "instance1",
                        "query",
                        SpanKind.SERVER,
                        start,
                        end,
                        SpanStatus.OK,
                        "",
                        Map.of());
        var alternative =
                new TraceSpan(
                        id,
                        "0123456789abcdef",
                        null,
                        "orders",
                        "instance2",
                        "query",
                        SpanKind.SERVER,
                        start,
                        end,
                        SpanStatus.ERROR,
                        "",
                        Map.of());
        when(traces.trace(any()))
                .thenReturn(
                        new TraceView(
                                id,
                                "READY",
                                "INCOMPLETE",
                                List.of(
                                        new TraceView.Node(
                                                canonical,
                                                List.of(alternative),
                                                0,
                                                0,
                                                60000,
                                                List.of("CONFLICTING_SPAN"))),
                                List.of(),
                                List.of("CONFLICTING_SPAN"),
                                false,
                                start,
                                end,
                                "CLICKHOUSE"));
        var result =
                tools.execute(
                        task,
                        new DiagnosticModel.Call("1", "get_trace", "{\"traceId\":\"" + id + "\"}"),
                        () -> {});
        assertThat(result.services()).containsExactlyInAnyOrder("payments", "orders");
        assertThat(result.content()).contains("CONFLICTING_SPAN", "INCOMPLETE");
    }

    @Test
    void cancellationBetweenTopologyQueriesStopsSpanFetch() {
        var store = mock(SpanStore.class);
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        when(traces.search(any()))
                .thenAnswer(
                        call -> {
                            cancelled.set(true);
                            return new TraceQueries.SearchResult(
                                    List.of(
                                            new TraceMatch(
                                                    "0123456789abcdef0123456789abcdef",
                                                    start,
                                                    end,
                                                    1,
                                                    0)),
                                    false,
                                    "READY",
                                    start,
                                    end,
                                    "CLICKHOUSE");
                        });
        assertThatThrownBy(
                        () ->
                                new ServiceTopology(traces, store)
                                        .query(
                                                "orders",
                                                null,
                                                start,
                                                end,
                                                () -> {
                                                    if (cancelled.get())
                                                        throw new BusinessException(
                                                                "LEASE_LOST",
                                                                "cancelled",
                                                                org.springframework.http.HttpStatus
                                                                        .CONFLICT);
                                                }))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(store);
    }

    @Test
    void cancellationBeforeTopologyStopsBothOfItsUnderlyingQueries() {
        var store = mock(SpanStore.class);
        var realTopology = new ServiceTopology(traces, store);
        assertThatThrownBy(
                        () ->
                                realTopology.query(
                                        "orders",
                                        null,
                                        start,
                                        end,
                                        () -> {
                                            throw new BusinessException(
                                                    "LEASE_LOST",
                                                    "cancelled",
                                                    org.springframework.http.HttpStatus.CONFLICT);
                                        }))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(traces, store);
    }

    @Test
    void windowBeyondTheIngestionWatermarkIsFlaggedLaggingEvenWhenRowsAreReturned() throws Exception {
        var points = List.of(new MetricQueries.Point(start.plusSeconds(1), 1, 1, false));
        when(metrics.query(any())).thenReturn(new MetricQueries.Result(List.of(new MetricQueries.Series(null, points)),
                false, "READY", start, end, MetricAggregation.RAW, 60));
        var gated = tools;
        var call = new DiagnosticModel.Call("1", "query_metrics", "{\"name\":\"pool\",\"kind\":\"GAUGE\"}");

        var lagging = gated.execute(task, call, () -> {});
        assertThat(lagging.ingestionLagging()).isTrue();
        assertThat(json.readTree(lagging.content()).path("ingestion").asText()).isEqualTo("INGESTION_LAGGING");

        watermark.advance(IngestionWatermark.Signal.METRICS, end);
        var caughtUp = gated.execute(task, call, () -> {});
        assertThat(caughtUp.ingestionLagging()).isFalse();
        assertThat(json.readTree(caughtUp.content()).path("ingestion").asText()).isEqualTo("CAUGHT_UP");
    }
}

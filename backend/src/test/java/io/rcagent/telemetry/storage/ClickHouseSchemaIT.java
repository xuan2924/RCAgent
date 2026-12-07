package io.rcagent.telemetry.storage;

import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogQuery;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.signals.ObservationDiscovery;
import io.rcagent.telemetry.traces.ClickHouseSpans;
import io.rcagent.telemetry.traces.SpanKind;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.TraceMatch;
import io.rcagent.telemetry.traces.TraceSearch;
import io.rcagent.telemetry.traces.TraceSpan;
import io.rcagent.telemetry.traces.TraceWindow;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Real disposable ClickHouse: the shipped DDL builds on an empty volume and the existing adapters read/write it. */
class ClickHouseSchemaIT {
    static final String IMAGE = "clickhouse/clickhouse-server:25.3.3.42";
    static final List<String> DDL = List.of("001_logs.sql", "002_metrics.sql", "003_spans.sql", "004_v1_indexes_and_rollups.sql");
    static final String PASSWORD = UUID.randomUUID().toString();
    static final ObjectMapper JSON = new ObjectMapper();
    static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    static final Instant T = Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofMinutes(10));
    static GenericContainer<?> ch;
    static ClickHouseV2 http;

    @BeforeAll static void createSchemaOnEmptyVolume() throws Exception {
        ch = new GenericContainer<>(IMAGE).withEnv("CLICKHOUSE_PASSWORD", PASSWORD)
            .withExposedPorts(8123).waitingFor(Wait.forHttp("/ping"));
        ch.start();
        for (String ddl : DDL) {
            ch.copyFileToContainer(MountableFile.forHostPath(Path.of("../deploy/clickhouse", ddl).toAbsolutePath()), "/tmp/ddl.sql");
            var result = ch.execInContainer("sh", "-c", "clickhouse-client --password \"$CLICKHOUSE_PASSWORD\" --multiquery < /tmp/ddl.sql");
            assertThat(result.getExitCode()).as(ddl + ": " + result.getStderr()).isZero();
        }
        http = new ClickHouseV2(new TelemetryProperties(URI.create("http://" + ch.getHost() + ":" + ch.getMappedPort(8123)),
            "default", PASSWORD), new StorageAdmission());
    }

    @AfterAll static void removeContainer() {
        if (http != null) http.close();
        if (ch != null) ch.stop();
    }

    @Test void tablesPartitionByDayWithTimeLedMetricsMapLabelsSpanProjectionAndHourlyCatalog() {
        for (String table : List.of("logs", "metrics", "spans"))
            assertThat(scalar("SELECT partition_key FROM system.tables WHERE database='rcagent' AND name='" + table + "'"))
                .as(table).isEqualTo("toYYYYMMDD(observedAt)");
        assertThat(scalar("SELECT sorting_key FROM system.tables WHERE database='rcagent' AND name='metrics'"))
            .startsWith("service, name, timestampMillis");
        assertThat(scalar("SELECT type FROM system.columns WHERE database='rcagent' AND table='metrics' AND name='labels'"))
            .startsWith("Map(");
        assertThat(scalar("SELECT create_table_query FROM system.tables WHERE database='rcagent' AND name='spans'"))
            .contains("PROJECTION");
        assertThat(scalar("SELECT count() FROM system.tables WHERE database='rcagent' AND name IN ('observation_catalog_1h','observation_catalog_1h_logs_mv',"
            + "'observation_catalog_1h_metrics_mv','observation_catalog_1h_spans_mv','metrics_1m','metrics_1m_mv')"))
            .isEqualTo("6");
        assertThat(scalar("SELECT create_table_query FROM system.tables WHERE database='rcagent' AND name='logs'"))
            .contains("bodyLower").contains("tokenbf_v1").contains("attributesJson");
        assertThat(scalar("SELECT sorting_key FROM system.tables WHERE database='rcagent' AND name='metrics_1m'"))
            .startsWith("service, name, kind, minuteMillis");
    }

    @Test void logsSplitBodyAndAttributesWhileTraceIdQueriesCrossServices() {
        var logs = new ClickHouseLogs(http, JSON);
        String trace = UUID.randomUUID().toString().replace("-", "");
        var first = new LogEntry(UUID.randomUUID(), T, "logs-split-a", "i-1", "ERROR", "payment failed for order 42", trace, null);
        var second = new LogEntry(UUID.randomUUID(), T.plusMillis(1), "logs-split-b", "i-2", "ERROR", "upstream timeout", trace, null);
        logs.append(List.of(first, second));
        var cross = logs.query(new LogQuery(null, null, T.minusSeconds(60), T.plusSeconds(60), null, trace, 10, 0));
        assertThat(cross).extracting(LogEntry::service).containsExactlyInAnyOrder("logs-split-a", "logs-split-b");
        assertThat(logs.query(new LogQuery("logs-split-a", null, T.minusSeconds(60), T.plusSeconds(60), "attributes", null, 10, 0))).isEmpty();
        assertThat(logs.query(new LogQuery("logs-split-a", null, T.minusSeconds(60), T.plusSeconds(60), "payment", null, 10, 0))).hasSize(1);
    }

    @Test void logPatternsMaskHighCardinalityValuesBeforeGrouping() {
        var logs = new ClickHouseLogs(http, JSON);
        String uuid = UUID.randomUUID().toString();
        logs.append(List.of(new LogEntry(UUID.randomUUID(), T, "logs-pattern", "i-1", "ERROR",
                "order " + uuid + " from 10.1.2.3 at 2026-01-01T00:00:00Z failed", null, null)));
        var patterns = logs.patterns(new LogQuery("logs-pattern", null, T.minusSeconds(60), T.plusSeconds(60), null, null, 10, 0));
        assertThat(patterns).hasSize(1);
        assertThat(patterns.getFirst().pattern()).contains("<uuid>", "<ip>").doesNotContain(uuid);
    }

    @Test void traceSearchFiltersErrorSlowAndOperationServerSide() {
        var spans = new ClickHouseSpans(http, JSON, VALIDATOR);
        String errorTrace = UUID.randomUUID().toString().replace("-", "");
        String healthyTrace = UUID.randomUUID().toString().replace("-", "");
        spans.append(List.of(
                new TraceSpan(errorTrace, "00000000000000c1", null, "schema-trace-filter", "i-1", "checkout", SpanKind.SERVER,
                        T, T.plusMillis(500), SpanStatus.ERROR, "timeout", Map.of()),
                new TraceSpan(healthyTrace, "00000000000000c2", null, "schema-trace-filter", "i-1", "health", SpanKind.SERVER,
                        T, T.plusMillis(10), SpanStatus.OK, "", Map.of())));
        var window = new TraceSearch("schema-trace-filter", null, T.minusSeconds(60), T.plusSeconds(60), null, 10);
        assertThat(spans.search(window)).extracting(TraceMatch::traceId).containsExactlyInAnyOrder(errorTrace, healthyTrace);
        assertThat(spans.search(new TraceSearch("schema-trace-filter", null, T.minusSeconds(60), T.plusSeconds(60), null, 10,
                SpanStatus.ERROR, null, null))).extracting(TraceMatch::traceId).containsExactly(errorTrace);
        assertThat(spans.search(new TraceSearch("schema-trace-filter", null, T.minusSeconds(60), T.plusSeconds(60), null, 10,
                null, 200, null))).extracting(TraceMatch::traceId).containsExactly(errorTrace);
        assertThat(spans.search(new TraceSearch("schema-trace-filter", null, T.minusSeconds(60), T.plusSeconds(60), null, 10,
                null, null, "health"))).extracting(TraceMatch::traceId).containsExactly(healthyTrace);
    }

    @Test void counterAnalysisBreaksTheRawRowCeilingAndMultiLabelCrossInstanceAggregationWorks() {
        var store = new ClickHouseMetrics(http, JSON);
        var queries = new io.rcagent.telemetry.metrics.MetricQueries(store, VALIDATOR);
        Instant base = T.minusSeconds(100);
        var counters = new ArrayList<MetricSample>();
        for (int i = 0; i <= 2500; i++) {
            counters.add(new MetricSample(UUID.randomUUID(), base.plusMillis(i * 10L), "metrics-pushdown", "i-1",
                    "requests_total", MetricKind.COUNTER, "1", Map.of(), (double) i));
        }
        store.append(counters);
        var changes = queries.counterChanges(new MetricQuery("metrics-pushdown", "requests_total", MetricKind.COUNTER,
                "i-1", base, base.plusSeconds(30), MetricAggregation.RAW, 60, 2000));
        assertThat(changes).singleElement().satisfies(change -> {
            assertThat(change.samples()).isEqualTo(2501);
            assertThat(change.increase()).isEqualTo(2500.0);
        });

        Instant windowStart = T.minusSeconds(60);
        var gauge = new ArrayList<MetricSample>();
        for (var instance : List.of("i-1", "i-2")) {
            gauge.add(new MetricSample(UUID.randomUUID(), T, "metrics-labels", instance, "load", MetricKind.GAUGE, "1",
                    Map.of("route", "/orders", "state", "used"), instance.equals("i-1") ? 10.0 : 20.0));
        }
        store.append(gauge);
        var summed = queries.query(new MetricQuery("metrics-labels", "load", MetricKind.GAUGE, null,
                windowStart, T.plusSeconds(60), MetricAggregation.SUM, 60, 100, null, null,
                Map.of("route", "/orders", "state", "used"), true));
        assertThat(summed.series()).singleElement().satisfies(series -> {
            assertThat(series.identity().instance()).isEqualTo("*");
            assertThat(series.points().getFirst().value()).isEqualTo(30.0);
        });
        var idle = queries.query(new MetricQuery("metrics-labels", "load", MetricKind.GAUGE, null,
                windowStart, T.plusSeconds(60), MetricAggregation.SUM, 60, 100, null, null,
                Map.of("route", "/orders", "state", "idle"), true));
        assertThat(idle.state()).isEqualTo("NO_DATA");
    }

    @Test void logWrittenThroughAdapterIsReadBack() {
        var logs = new ClickHouseLogs(http, JSON);
        var entry = new LogEntry(UUID.randomUUID(), T, "schema-logs", "i-1", "ERROR", "pool exhausted 42", null, null);
        logs.append(List.of(entry));
        var read = logs.query(new LogQuery("schema-logs", null, T.minusSeconds(60), T.plusSeconds(60), "exhausted", null, 10, 0));
        assertThat(read).containsExactly(entry);
    }

    @Test void metricLabelsSurviveNativeMapStorageAndFilterByLabel() {
        var metrics = new ClickHouseMetrics(http, JSON);
        var labels = Map.of("pool", "main", "state", "used");
        metrics.append(List.of(new MetricSample(UUID.randomUUID(), T, "schema-metrics", "i-1", "db_pool_connections",
            MetricKind.GAUGE, "1", labels, 7.0)));
        var used = metrics.query(new MetricQuery("schema-metrics", "db_pool_connections", MetricKind.GAUGE, null,
            T.minusSeconds(60), T.plusSeconds(60), MetricAggregation.RAW, 1, 10, "state", "used"));
        assertThat(used).hasSize(1);
        assertThat(used.getFirst().value()).isEqualTo(7.0);
        assertThat(used.getFirst().identity().labels()).isEqualTo(labels);
        var idle = metrics.query(new MetricQuery("schema-metrics", "db_pool_connections", MetricKind.GAUGE, null,
            T.minusSeconds(60), T.plusSeconds(60), MetricAggregation.RAW, 1, 10, "state", "idle"));
        assertThat(idle).isEmpty();
    }

    @Test void spanIsFoundByTraceAndByServiceSearch() {
        var spans = new ClickHouseSpans(http, JSON, VALIDATOR);
        String traceId = UUID.randomUUID().toString().replace("-", "");
        var span = new TraceSpan(traceId, "00000000000000a1", null, "schema-spans", "i-1", "GET /orders", SpanKind.SERVER,
            T, T.plusMillis(250), SpanStatus.ERROR, "timeout", Map.of("http.status_code", "504"));
        spans.append(List.of(span));
        assertThat(spans.trace(new TraceWindow(traceId, T.minusSeconds(60), T.plusSeconds(60)))).containsExactly(span);
        var matches = spans.search(new TraceSearch("schema-spans", null, T.minusSeconds(60), T.plusSeconds(60), null, 10));
        assertThat(matches).extracting(TraceMatch::traceId).containsExactly(traceId);
        assertThat(matches.getFirst().matchedErrorCount()).isEqualTo(1);
    }

    @Test void discoveryReadsServicesAndLabelKeysFromTheHourlyCatalog() {
        new ClickHouseMetrics(http, JSON).append(List.of(new MetricSample(UUID.randomUUID(), T, "schema-catalog", "i-1",
            "http_requests_total", MetricKind.COUNTER, "1", Map.of("route", "/orders", "code", "500"), 3.0)));
        var discovery = new ObservationDiscovery(http, JSON);
        // Past-only window (T is 10 minutes ago) that overlaps T's hour.
        var start = T.minus(Duration.ofHours(1));
        var end = T.plusSeconds(60);
        assertThat(discovery.services(start, end).services()).contains("schema-catalog");
        var metrics = discovery.metrics("schema-catalog", start, end).metrics();
        assertThat(metrics).singleElement().satisfies(metric -> {
            assertThat(metric.name()).isEqualTo("http_requests_total");
            assertThat(metric.kind()).isEqualTo(MetricKind.COUNTER);
            assertThat(metric.labelKeys()).containsExactly("code", "route");
        });
    }

    private static String scalar(String sql) {
        return http.query(sql + " FORMAT TabSeparatedRaw", Map.of()).trim();
    }
}

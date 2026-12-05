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

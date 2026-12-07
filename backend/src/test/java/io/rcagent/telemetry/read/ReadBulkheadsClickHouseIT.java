package io.rcagent.telemetry.read;

import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogQueries;
import io.rcagent.telemetry.logs.LogQuery;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.signals.ServiceTopology;
import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;
import io.rcagent.telemetry.traces.ClickHouseSpans;
import io.rcagent.telemetry.traces.SpanKind;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.TraceQueries;
import io.rcagent.telemetry.traces.TraceSearch;
import io.rcagent.telemetry.traces.TraceSpan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Real disposable ClickHouse: UI and Agent read bulkheads isolate each other while the reads hit real storage. */
class ReadBulkheadsClickHouseIT {
    static final String IMAGE = "clickhouse/clickhouse-server:25.3.3.42";
    static final List<String> DDL = List.of("001_logs.sql", "002_metrics.sql", "003_spans.sql", "004_v1_indexes_and_rollups.sql");
    static final String PASSWORD = System.getenv().getOrDefault("CLICKHOUSE_IT_PASSWORD", "it-" + UUID.randomUUID());
    static final ObjectMapper JSON = new ObjectMapper();
    static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    static final Instant T = Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofMinutes(10));
    static final String SERVICE = "bulkhead-it";
    static GenericContainer<?> ch;
    static ClickHouseV2 http;
    static LogQueries logs;
    static MetricQueries metrics;
    static TraceQueries traces;
    static ServiceTopology topology;

    private final ExecutorService pool = new ThreadPoolExecutor(8, 8, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16));
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeAll static void startClickHouseAndSeed() throws Exception {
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
        var logStore = new ClickHouseLogs(http, JSON);
        var metricStore = new ClickHouseMetrics(http, JSON);
        var spanStore = new ClickHouseSpans(http, JSON, VALIDATOR);
        logs = new LogQueries(logStore, VALIDATOR);
        metrics = new MetricQueries(metricStore, VALIDATOR);
        traces = new TraceQueries(spanStore, VALIDATOR);
        topology = new ServiceTopology(traces, spanStore);
        logStore.append(List.of(new LogEntry(UUID.randomUUID(), T, SERVICE, "i-1", "ERROR", "pool exhausted 7", null, null)));
        metricStore.append(List.of(new MetricSample(UUID.randomUUID(), T, SERVICE, "i-1", "db_pool_connections",
            MetricKind.GAUGE, "1", Map.of("state", "used"), 9.0)));
        String traceId = UUID.randomUUID().toString().replace("-", "");
        spanStore.append(List.of(new TraceSpan(traceId, "00000000000000b1", null, SERVICE, "i-1", "GET /orders", SpanKind.SERVER,
            T, T.plusMillis(120), SpanStatus.OK, null, Map.of())));
    }

    @AfterAll static void removeContainer() {
        if (http != null) http.close();
        if (ch != null) ch.stop();
    }

    @AfterEach void stop() { release.countDown(); pool.shutdownNow(); }

    @Test void fullAgentBulkheadRejectsWhileUiReadsReturnRealLogsMetricsTracesAndTopology() throws Exception {
        var bulkheads = new ReadBulkheads(2, 1, Duration.ofMillis(50));
        var held = holdAgentPermit(bulkheads);
        long begin = System.nanoTime();
        assertThatThrownBy(() -> bulkheads.agent(() -> logs.query(logQuery())))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("READ_BULKHEAD_FULL"));
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(1));

        assertThat(bulkheads.ui(() -> logs.query(logQuery())).rows()).hasSize(1);
        var metricResult = bulkheads.ui(() -> metrics.query(new MetricQuery(SERVICE, "db_pool_connections", MetricKind.GAUGE, null,
            T.minusSeconds(60), T.plusSeconds(60), MetricAggregation.RAW, 1, 10, "state", "used")));
        assertThat(metricResult.series()).hasSize(1);
        assertThat(bulkheads.ui(() -> traces.search(new TraceSearch(SERVICE, null, T.minusSeconds(60), T.plusSeconds(60), null, 10))).traces())
            .hasSize(1);
        assertThat(bulkheads.ui(() -> topology.query(SERVICE, null, T.minusSeconds(60), T.plusSeconds(60))).nodes()).isNotEmpty();

        release.countDown();
        held.get(2, TimeUnit.SECONDS);
    }

    /** Four UI reads already inside ClickHouse must not consume the Agent or Recovery read budget. */
    @Test void fourSlowUiQueriesCannotStarveAgentOrRecoveryReads() throws Exception {
        var bulkheads = new ReadBulkheads(4, 1, 1, Duration.ofMillis(200));
        var started = new CountDownLatch(4);
        var ui = new java.util.ArrayList<Future<String>>();
        for (int i = 0; i < 4; i++) {
            ui.add(pool.submit(() -> bulkheads.ui(() -> {
                started.countDown();
                return http.query("SELECT sleep(2) FORMAT TabSeparatedRaw", Map.of());
            })));
        }
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(300); // the four sleeping queries have acquired their storage/network slots
        assertThat(bulkheads.agent(() -> logs.query(logQuery())).rows()).hasSize(1);
        assertThat(bulkheads.recovery(() -> logs.query(logQuery())).rows()).hasSize(1);
        for (var future : ui) future.get(10, TimeUnit.SECONDS);
    }

    @Test void permitIsReleasedAfterAClickHouseErrorAndTheNextRealReadSucceeds() {
        var bulkheads = new ReadBulkheads(1, 1, Duration.ofMillis(50));
        assertThatThrownBy(() -> bulkheads.agent(() -> http.query("SELECT * FROM rcagent.no_such_table FORMAT TabSeparatedRaw", Map.of())))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isNotEqualTo("READ_BULKHEAD_FULL"));
        assertThat(bulkheads.agent(() -> logs.query(logQuery())).rows()).hasSize(1);
    }

    private static LogQuery logQuery() {
        return new LogQuery(SERVICE, null, T.minusSeconds(60), T.plusSeconds(60), "exhausted", null, 10, 0);
    }

    private Future<String> holdAgentPermit(ReadBulkheads bulkheads) throws InterruptedException {
        var started = new CountDownLatch(1);
        var future = pool.submit(() -> bulkheads.agent(() -> {
            started.countDown();
            try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return "slow";
        }));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        return future;
    }
}

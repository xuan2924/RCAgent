package io.rcagent.telemetry.traces;

import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;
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
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Real disposable ClickHouse: a parent Span outside the query window is backfilled from storage only within +-5 minutes. */
class TraceParentBackfillClickHouseIT {
    static final String IMAGE = "clickhouse/clickhouse-server:25.3.3.42";
    static final List<String> DDL = List.of("001_logs.sql", "002_metrics.sql", "003_spans.sql", "004_v1_indexes_and_rollups.sql");
    /** Read from the environment when provided; otherwise a random per-run password. Never a fixed literal. */
    static final String PASSWORD = Optional.ofNullable(System.getenv("CLICKHOUSE_IT_PASSWORD"))
        .filter(value -> !value.isBlank()).orElseGet(() -> "it-" + UUID.randomUUID());
    static final ObjectMapper JSON = new ObjectMapper();
    static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    static final Instant START = Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofMinutes(30));
    static final Instant END = START.plus(Duration.ofMinutes(10));
    static final String SERVICE = "backfill-it";
    static GenericContainer<?> ch;
    static ClickHouseV2 http;
    static ClickHouseSpans spans;
    static TraceQueries traces;

    @BeforeAll static void startClickHouse() throws Exception {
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
        spans = new ClickHouseSpans(http, JSON, VALIDATOR);
        traces = new TraceQueries(spans, VALIDATOR);
    }

    @AfterAll static void removeContainer() {
        if (http != null) http.close();
        if (ch != null) ch.stop();
    }

    @Test void parentThreeMinutesBeforeTheWindowIsBackfilledFromRealStorage() {
        String trace = traceId();
        spans.append(List.of(
            span(trace, 1, null, START.minus(Duration.ofMinutes(3)), START.plusSeconds(30)),
            span(trace, 2, 1, START.plusSeconds(1), START.plusSeconds(20))));
        assertThat(spans.trace(new TraceWindow(trace, START, END))).extracting(TraceSpan::spanId).containsExactly(id(2));

        var result = traces.trace(new TraceWindow(trace, START, END));
        assertThat(result.nodes()).extracting(n -> n.span().spanId()).containsExactly(id(1), id(2));
        assertThat(result.nodes().get(1).depth()).isEqualTo(1);
        assertThat(result.missingParentIds()).isEmpty();
        assertThat(result.warnings()).doesNotContain("MISSING_PARENT");
        assertThat(result.start()).isEqualTo(START);
        assertThat(result.end()).isEqualTo(END);
    }

    @Test void parentSixMinutesBeforeTheWindowStaysMissing() {
        String trace = traceId();
        spans.append(List.of(
            span(trace, 1, null, START.minus(Duration.ofMinutes(6)), START.plusSeconds(30)),
            span(trace, 2, 1, START.plusSeconds(1), START.plusSeconds(20))));
        assertThat(spans.trace(new TraceWindow(trace, START.minus(Duration.ofMinutes(7)), END)))
            .as("the parent really is stored").extracting(TraceSpan::spanId).contains(id(1));

        var result = traces.trace(new TraceWindow(trace, START, END));
        assertThat(result.nodes()).extracting(n -> n.span().spanId()).containsExactly(id(2));
        assertThat(result.missingParentIds()).containsExactly(id(1));
        assertThat(result.warnings()).contains("MISSING_PARENT");
        assertThat(result.completeness()).isEqualTo("INCOMPLETE");
    }

    @Test void ancestorChainInsideTheMarginIsAdoptedButSiblingsAreNot() {
        String trace = traceId();
        spans.append(List.of(
            span(trace, 1, null, START.minus(Duration.ofMinutes(4)), START.plusSeconds(60)),
            span(trace, 2, 1, START.minus(Duration.ofMinutes(2)), START.plusSeconds(40)),
            span(trace, 3, 1, START.minus(Duration.ofMinutes(1)), START.minusSeconds(30)),
            span(trace, 4, 2, START.plusSeconds(1), START.plusSeconds(20)),
            span(trace, 5, 1, END.plus(Duration.ofMinutes(2)), END.plus(Duration.ofMinutes(3)))));

        var result = traces.trace(new TraceWindow(trace, START, END));
        assertThat(result.nodes()).extracting(n -> n.span().spanId()).containsExactly(id(1), id(2), id(4));
        assertThat(result.nodes()).extracting(TraceView.Node::depth).containsExactly(0, 1, 2);
        assertThat(result.missingParentIds()).isEmpty();
    }

    private static String traceId() { return UUID.randomUUID().toString().replace("-", ""); }
    private static String id(int value) { return String.format("%016x", value); }
    private static TraceSpan span(String trace, int id, Integer parent, Instant start, Instant end) {
        return new TraceSpan(trace, id(id), parent == null ? null : id(parent), SERVICE, "i-1", "op-" + id, SpanKind.SERVER,
            start, end, SpanStatus.OK, "", Map.of());
    }
}

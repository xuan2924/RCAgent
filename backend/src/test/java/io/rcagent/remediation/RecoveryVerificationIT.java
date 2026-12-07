package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.ingest.InMemoryIngestionWatermark;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import java.net.URI;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Real PostgreSQL + real ClickHouse prove the acceptance behavior end to end. The metric rows are a
 * faithful local stand-in for mock-source frames (same names, labels, GAUGE/COUNTER semantics).
 */
@Testcontainers
class RecoveryVerificationIT {
    static final String PG_IMAGE = "pgvector/pgvector:0.8.0-pg17";
    static final String CH_IMAGE = "clickhouse/clickhouse-server:25.3.3.42";
    static final List<String> DDL =
            List.of(
                    "001_logs.sql",
                    "002_metrics.sql",
                    "003_spans.sql",
                    "004_v1_indexes_and_rollups.sql");
    static final String CH_PASSWORD = UUID.randomUUID().toString();

    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse(PG_IMAGE).asCompatibleSubstituteFor("postgres"));
    @Container static final GenericContainer<?> clickhouse = new GenericContainer<>(CH_IMAGE)
            .withEnv("CLICKHOUSE_PASSWORD", CH_PASSWORD)
            .withExposedPorts(8123)
            .waitingFor(Wait.forHttp("/ping"));

    static ClickHouseV2 transport;
    static ValidatorFactory validators;
    static Validator validator;
    static ObjectMapper json;

    HikariDataSource ds;
    JdbcTemplate db;
    ClickHouseMetrics metricStore;
    RecoveryVerificationStore store;
    RemediationRequestStore requests;
    IngestionWatermark watermark;
    Instant start;
    Instant end;
    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();

    @BeforeAll
    static void startInfrastructure() throws Exception {
        for (String ddl : DDL) {
            clickhouse.copyFileToContainer(
                    MountableFile.forHostPath(Path.of("../deploy/clickhouse", ddl).toAbsolutePath()),
                    "/tmp/ddl.sql");
            var result =
                    clickhouse.execInContainer(
                            "sh",
                            "-c",
                            "clickhouse-client --password \"$CLICKHOUSE_PASSWORD\" --multiquery < /tmp/ddl.sql");
            assertThat(result.getExitCode()).as(ddl + ": " + result.getStderr()).isZero();
        }
        transport =
                new ClickHouseV2(
                        new TelemetryProperties(
                                URI.create(
                                        "http://"
                                                + clickhouse.getHost()
                                                + ":"
                                                + clickhouse.getMappedPort(8123)),
                                "default",
                                CH_PASSWORD),
                        new StorageAdmission());
        json = new ObjectMapper();
        validators = Validation.buildDefaultValidatorFactory();
        validator = validators.getValidator();
    }

    @AfterAll
    static void stopInfrastructure() {
        if (transport != null) transport.close();
        if (validators != null) validators.close();
    }

    @BeforeEach
    void setup() throws Exception {
        // Near real time so the 30-day TTL cannot drop synthetic rows; off a minute boundary so the
        // query uses the raw ClickHouse table rather than the materialized rollup path.
        end = Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        if (end.getEpochSecond() % 60 == 0) end = end.minusSeconds(1);
        start = end.minusSeconds(60);
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute(
                "TRUNCATE recovery_verification_job, recovery_verification, remediation_request,"
                        + " agent_report, diagnosis_task CASCADE");
        transport.execute("TRUNCATE TABLE rcagent.metrics");
        transport.execute("TRUNCATE TABLE rcagent.metrics_1m");
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,created_at,completed_run)"
                        + " VALUES (?,?,?,clock_timestamp()-interval '1 hour',clock_timestamp(),'COMPLETED','operator',clock_timestamp(),?)",
                task,
                "symptom",
                "orders",
                run);
        db.update(
                "INSERT INTO agent_report(run_id,task_id,content,created_at) VALUES (?,?,'{}',clock_timestamp())",
                run,
                task);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(
                new ClassPathResource("mappers/RemediationRequestMapper.xml"),
                new ClassPathResource("mappers/RecoveryVerificationMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        store = new RecoveryVerificationStore(session.getMapper(RecoveryVerificationMapper.class),
                io.rcagent.outbox.OutboundEventRecorder.noop());
        requests = new RemediationRequestStore(session.getMapper(RemediationRequestMapper.class),
                io.rcagent.outbox.OutboundEventRecorder.noop());
        metricStore = new ClickHouseMetrics(transport, json);
        watermark = new InMemoryIngestionWatermark();
    }

    @AfterEach
    void close() {
        ds.close();
    }

    @Test
    void aWrongPlanThatLeavesTheRealRootCauseInPlaceIsNotRecovered() {
        UUID request = dispatched("EXPAND_DB_POOL", "{\"status\":\"APPLIED\"}");
        seedScenario("orders", false);

        var history = verify(request, rules(), 1);

        assertThat(history).hasSize(1);
        assertThat(history.getFirst().verdict()).isEqualTo("NOT_RECOVERED");
        assertThat(history.getFirst().reason()).contains("downstream-duration");
        assertThat(history.getFirst().observations()).contains("\"NOT_MET\"");
        assertThat(history.getFirst().terminal())
                .as("the last allowed check is terminal even when it did not recover")
                .isTrue();
    }

    @Test
    void metricsThatReturnToBaselineAppendASimulatedRecoveredVersion() {
        UUID request = dispatched("EXPAND_DB_POOL", "{\"status\":\"APPLIED\"}");
        seedScenario("orders", true);

        var history = verify(request, rules(), 1);

        assertThat(history).singleElement().satisfies(version -> {
            assertThat(version.verdict()).isEqualTo("RECOVERED");
            assertThat(version.reason()).isEqualTo("ALL_RULES_MET");
            assertThat(version.windowStart()).isEqualTo(start);
            assertThat(version.windowEnd()).isEqualTo(end);
            assertThat(version.terminal()).isTrue();
        });
        assertThat(
                        db.queryForObject(
                                "SELECT completed_at IS NOT NULL FROM recovery_verification_job WHERE request_id=?",
                                Boolean.class,
                                request))
                .isTrue();
    }

    @Test
    void aLaggingIngestionWatermarkIsInsufficientDataNeverRecovered() {
        UUID request = dispatched("EXPAND_DB_POOL", "{\"status\":\"APPLIED\"}");
        seedScenario("orders", true);
        watermark = new InMemoryIngestionWatermark();
        preScheduled(request);

        var worker = worker(rules(), 1);
        assertThat(worker.drain()).isOne();

        var history = store.history(task, request);
        assertThat(history).singleElement().satisfies(version -> {
            assertThat(version.verdict()).isEqualTo("INSUFFICIENT_DATA");
            assertThat(version.reason()).contains("INGESTION_LAGGING");
        });
    }

    @Test
    void aCounterResetIsNotMistakenForRecovery() {
        UUID request = dispatched("EXPAND_DB_POOL", "{\"status\":\"APPLIED\"}");
        gauge("orders", "log.error.count", MetricKind.COUNTER, "1", Map.of(), 0, 10, 0);
        preScheduled(request);
        watermark.advance(IngestionWatermark.Signal.METRICS, end);

        var worker =
                worker(
                        rulesOnly(
                                new RecoveryRule(
                                        "error-counter",
                                        "log.error.count",
                                        null,
                                        MetricKind.COUNTER,
                                        MetricAggregation.RAW,
                                        RecoveryRule.Comparison.LTE,
                                        10,
                                        null,
                                        null,
                                        null)),
                        1);
        assertThat(worker.drain()).isOne();

        var history = store.history(task, request);
        assertThat(history).singleElement().satisfies(version -> {
            assertThat(version.verdict()).isEqualTo("INSUFFICIENT_DATA");
            assertThat(version.reason()).containsIgnoringCase("reset");
            assertThat(version.verdict()).isNotEqualTo("RECOVERED");
        });
    }

    @Test
    void everyRecheckAppendsAVersionAndKeepsTheOldOne() {
        UUID request = dispatched("EXPAND_DB_POOL", "{\"status\":\"APPLIED\"}");
        seedScenario("orders", false);
        preScheduled(request);
        watermark.advance(IngestionWatermark.Signal.METRICS, end);

        var worker = worker(rules(), 2);
        assertThat(worker.drain()).isOne();
        assertThat(store.history(task, request)).hasSize(1);
        db.update(
                "UPDATE recovery_verification_job SET next_check_at=clock_timestamp()-interval '1 second' WHERE request_id=?",
                request);
        assertThat(worker.drain()).isOne();

        var history = store.history(task, request);
        assertThat(history).extracting(RecoveryVerificationMapper.Row::version)
                .containsExactly(1, 2);
        assertThat(history).extracting(RecoveryVerificationMapper.Row::verdict)
                .containsExactly("NOT_RECOVERED", "NOT_RECOVERED");
        assertThat(history).extracting(RecoveryVerificationMapper.Row::terminal)
                .as("only the final version of a completed schedule is terminal")
                .containsExactly(false, true);
    }

    @Test
    void oneCorruptReceiptDoesNotBlockAnotherVerification() {
        UUID corrupt = dispatched("EXPAND_DB_POOL", "not-json{{{");
        UUID healthy = dispatched("EXPAND_DB_POOL", "{\"status\":\"APPLIED\"}");
        seedScenario("orders", true);
        preScheduled(corrupt);
        preScheduled(healthy);
        watermark.advance(IngestionWatermark.Signal.METRICS, end);

        assertThat(worker(rules(), 1).drain()).isEqualTo(2);

        assertThat(store.history(task, corrupt)).singleElement()
                .extracting(RecoveryVerificationMapper.Row::verdict)
                .isEqualTo("RECOVERED");
        assertThat(store.history(task, healthy)).singleElement()
                .extracting(RecoveryVerificationMapper.Row::verdict)
                .isEqualTo("RECOVERED");
    }

    private List<RecoveryVerificationMapper.Row> verify(
            UUID request, RecoveryRuleSet rules, int maxChecks) {
        preScheduled(request);
        watermark.advance(IngestionWatermark.Signal.METRICS, end);
        assertThat(worker(rules, maxChecks).drain()).isOne();
        return store.history(task, request);
    }

    private RecoveryVerificationWorker worker(RecoveryRuleSet rules, int maxChecks) {
        var properties =
                new RecoveryProperties(
                        true, "baseline-health-v1", 0, 60, 30, maxChecks, 30, 8, 1000,
                        List.of());
        var verifier =
                new RecoveryVerifier(
                        rules, new MetricQueries(metricStore, validator), watermark, json);
        return new RecoveryVerificationWorker(
                store, verifier, properties, Clock.fixed(end, ZoneOffset.UTC), json);
    }

    private void preScheduled(UUID request) {
        store.scheduleMissing(0);
        db.update(
                "UPDATE recovery_verification_job SET created_at=?, next_check_at=clock_timestamp()-interval '1 second'"
                        + " WHERE request_id=?",
                Timestamp.from(end.minusSeconds(90)),
                request);
    }

    private RecoveryRuleSet rules() {
        return ruleSet(baselineRules());
    }

    private RecoveryRuleSet rulesOnly(RecoveryRule... rules) {
        return ruleSet(List.of(rules));
    }

    private RecoveryRuleSet ruleSet(List<RecoveryRule> rules) {
        return new RecoveryRuleSet(
                new RecoveryProperties(
                        true, "baseline-health-v1", 10, 60, 30, 5, 30, 4, 1000, rules));
    }

    private List<RecoveryRule> baselineRules() {
        return List.of(
                gaugeRule("pool-pending", "db.client.connection.pending_requests", 0, null, null),
                gaugeRule("pool-used", "db.client.connection.count", 10, "state", "used"),
                gaugeRule("downstream-duration", "mock.downstream.duration", 500, null, null),
                gaugeRule("cpu-utilization", "mock.cpu.utilization", 90, null, null),
                gaugeRule("cpu-throttled", "mock.cpu.throttled", 0, null, null),
                gaugeRule("release-error-ratio", "mock.release.error_ratio", 0, null, null),
                new RecoveryRule(
                        "error-counter",
                        "log.error.count",
                        null,
                        MetricKind.COUNTER,
                        MetricAggregation.RAW,
                        RecoveryRule.Comparison.LTE,
                        0,
                        null,
                        null,
                        null));
    }

    private RecoveryRule gaugeRule(
            String key, String metric, double threshold, String labelKey, String labelValue) {
        return new RecoveryRule(
                key,
                metric,
                null,
                MetricKind.GAUGE,
                MetricAggregation.MAX,
                RecoveryRule.Comparison.LTE,
                threshold,
                null,
                labelKey,
                labelValue);
    }

    private void seedScenario(String service, boolean recovered) {
        // Baseline pool; the differing signal is the real fault, exactly like mock-source's
        // DOWNSTREAM_SLOW_CASCADE where an EXPAND_DB_POOL action is accepted but changes nothing.
        gauge(service, "db.client.connection.pending_requests", MetricKind.GAUGE, "1", Map.of(), 0);
        gauge(service, "db.client.connection.count", MetricKind.GAUGE, "{connection}", Map.of("state", "used"), 6);
        gauge(service, "mock.downstream.duration", MetricKind.GAUGE, "ms", Map.of(), recovered ? 15 : 2500);
        gauge(service, "mock.cpu.utilization", MetricKind.GAUGE, "%", Map.of(), 20);
        gauge(service, "mock.cpu.throttled", MetricKind.GAUGE, "1", Map.of(), 0);
        gauge(service, "mock.release.error_ratio", MetricKind.GAUGE, "%", Map.of("version", "v2"), 0);
        gauge(
                service,
                "log.error.count",
                MetricKind.COUNTER,
                "1",
                Map.of(),
                recovered ? 5 : 0,
                recovered ? 5 : 10);
    }

    private void gauge(
            String service,
            String name,
            MetricKind kind,
            String unit,
            Map<String, String> labels,
            double... values) {
        var samples = new ArrayList<MetricSample>();
        for (int index = 0; index < values.length; index++) {
            samples.add(
                    new MetricSample(
                            UUID.randomUUID(),
                            start.plusSeconds(10L + index * 10L),
                            service,
                            "instance-one",
                            name,
                            kind,
                            unit,
                            labels,
                            values[index]));
        }
        metricStore.append(samples);
    }

    private UUID dispatched(String action, String receipt) {
        UUID request = UUID.randomUUID();
        db.update(
                "INSERT INTO remediation_request(id,task_id,run_id,action,parameters,fingerprint,state,"
                        + "requested_by,deadline_at,consumed_at,receipt)"
                        + " VALUES (?,?,?,?,'{\"service\":\"orders\"}'::jsonb,?,'DISPATCHED','operator',"
                        + "clock_timestamp()+interval '10 minutes',?,?)",
                request,
                task,
                run,
                action,
                "a".repeat(64),
                Timestamp.from(end.minusSeconds(90)),
                receipt);
        return request;
    }
}

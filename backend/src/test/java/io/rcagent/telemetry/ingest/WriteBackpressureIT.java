package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.storage.ClickHouseTransport;
import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;
import io.rcagent.telemetry.traces.ClickHouseSpans;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.logs.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import jakarta.validation.Validation;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Real disposable ClickHouse through ClickHouseV2. The slow write is a delay around the real insert; no Kafka broker, no stopped container. */
class WriteBackpressureIT {
    static final String PASSWORD = UUID.randomUUID().toString();
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    static final OtlpProperties TOPICS = new OtlpProperties("it.logs", "it.metrics", "it.spans");
    static GenericContainer<?> ch;
    static ClickHouseV2 http;
    static jakarta.validation.Validator validator;

    @BeforeAll static void start() throws Exception {
        ch = new GenericContainer<>("clickhouse/clickhouse-server:25.3.3.42").withEnv("CLICKHOUSE_PASSWORD", PASSWORD)
            .withExposedPorts(8123).waitingFor(Wait.forHttp("/ping"));
        ch.start();
        for (String ddl : List.of("001_logs.sql", "002_metrics.sql", "003_spans.sql", "004_v1_indexes_and_rollups.sql")) {
            ch.copyFileToContainer(MountableFile.forHostPath(Path.of("../deploy/clickhouse", ddl).toAbsolutePath()), "/tmp/ddl.sql");
            var result = ch.execInContainer("sh", "-c", "clickhouse-client --password \"$CLICKHOUSE_PASSWORD\" --multiquery < /tmp/ddl.sql");
            assertThat(result.getExitCode()).as(ddl + result.getStderr()).isZero();
        }
        http = new ClickHouseV2(new TelemetryProperties(URI.create("http://" + ch.getHost() + ":" + ch.getMappedPort(8123)), "default", PASSWORD), new StorageAdmission());
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @AfterAll static void stop() {
        if (http != null) http.close();
        if (ch != null) ch.stop();
    }

    interface Fault { void beforeInsert(); }

    static ClickHouseTransport around(Fault fault) {
        return new ClickHouseTransport() {
            public String query(String sql, Map<String, String> parameters) { return http.query(sql, parameters); }
            public void insertRows(String table, String columns, List<String> rows) { fault.beforeInsert(); http.insertRows(table, columns, rows); }
        };
    }

    static OtlpConsumer consumer(ClickHouseTransport transport, IngestionWatermark watermark, WriteBackpressure gate) {
        return new OtlpConsumer(new KafkaBatches(null, JSON), new OtlpDecoder(JSON), TOPICS, new LogIngestion(validator), new MetricIngestion(validator),
            new SpanIngestion(validator), new ClickHouseLogs(transport, JSON), new ClickHouseMetrics(transport, JSON),
            new ClickHouseSpans(transport, JSON, validator), watermark, gate);
    }

    static List<ConsumerRecord<String, byte[]>> logs(String service, Instant first, int count) {
        var scope = ScopeLogs.newBuilder();
        for (int i = 0; i < count; i++) {
            Instant t = first.plusMillis(i);
            scope.addLogRecords(LogRecord.newBuilder().setTimeUnixNano(t.getEpochSecond() * 1_000_000_000L + t.getNano()).setSeverityNumberValue(17)
                .setBody(AnyValue.newBuilder().setStringValue("row " + i)));
        }
        var resource = Resource.newBuilder()
            .addAttributes(KeyValue.newBuilder().setKey("service.name").setValue(AnyValue.newBuilder().setStringValue(service)))
            .addAttributes(KeyValue.newBuilder().setKey("service.instance.id").setValue(AnyValue.newBuilder().setStringValue("i-1"))).build();
        byte[] payload = ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource).addScopeLogs(scope)).build().toByteArray();
        return List.of(new ConsumerRecord<String, byte[]>(TOPICS.logTopic(), 0, 1, null, payload));
    }

    static String stored(String service) {
        return http.query("SELECT count() FROM logs FINAL WHERE service='" + service + "' FORMAT TabSeparatedRaw", Map.of()).trim();
    }

    @Test void slowRealWritePausesStoresTheWholeBatchAdvancesTheWatermarkAndResumesOnHealthyProbe() {
        String service = "bp-slow";
        Instant first = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(30);
        var calls = new CopyOnWriteArrayList<String>();
        var watermark = new InMemoryIngestionWatermark();
        var gate = new WriteBackpressure(new WriteBackpressure.Pausable() {
            public void pause() { calls.add("pause"); }
            public void resume() { calls.add("resume"); }
        }, Duration.ofMillis(100), System::nanoTime, http::ping);
        var consumer = consumer(around(() -> { try { Thread.sleep(400); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }), watermark, gate);
        Instant last = first.plusMillis(2);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, last)).isFalse();

        consumer.logs(logs(service, first, 3));

        assertThat(stored(service)).isEqualTo("3");
        assertThat(calls).containsExactly("pause");
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, last)).isTrue();
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, last.plusSeconds(1))).isFalse();
        try { Thread.sleep(2100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        gate.probe();
        assertThat(calls).containsExactly("pause", "resume");
    }

    @Test void failedRealWriteLeavesTheWatermarkUntouchedAndTheRedeliveredBatchIsStoredOnceWithoutLoss() {
        String service = "bp-fail";
        Instant first = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(30);
        var calls = new CopyOnWriteArrayList<String>();
        var watermark = new InMemoryIngestionWatermark();
        var gate = new WriteBackpressure(new WriteBackpressure.Pausable() {
            public void pause() { calls.add("pause"); }
            public void resume() { calls.add("resume"); }
        }, Duration.ofSeconds(5), System::nanoTime, http::ping);
        var failing = consumer(around(() -> { throw new io.rcagent.common.BusinessException("TELEMETRY_WRITE_FAILED", "unacknowledged", org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE); }), watermark, gate);
        var records = logs(service, first, 3);
        assertThatThrownBy(() -> failing.logs(records)).isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThat(stored(service)).isEqualTo("0");
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, first)).isFalse();
        assertThat(calls).containsExactly("pause");

        var healthy = consumer(around(() -> {}), watermark, gate);
        healthy.logs(records);
        healthy.logs(records); // Kafka redelivery: same eventIds, deduplicated by ReplacingMergeTree + FINAL
        assertThat(stored(service)).isEqualTo("3");
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, first.plusMillis(2))).isTrue();
        try { Thread.sleep(2100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        gate.probe();
        assertThat(calls).containsExactly("pause", "resume");
    }
}

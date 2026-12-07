package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;
import io.rcagent.telemetry.traces.ClickHouseSpans;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.ByteString;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.logs.v1.*;
import io.opentelemetry.proto.metrics.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import jakarta.validation.Validation;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.MountableFile;

/** Disposable Kafka + ClickHouse: a mixed OTLP batch stores every valid item and quarantines each invalid one with its reason. */
class OtlpPartialIsolationIT {
    static final String PASSWORD = UUID.randomUUID().toString();
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    static final OtlpProperties TOPICS = new OtlpProperties("it.otlp.logs", "it.otlp.metrics", "it.otlp.spans");
    static GenericContainer<?> ch;
    static KafkaContainer broker;
    static ClickHouseV2 http;
    static OtlpConsumer consumer;
    static ClickHouseLogs logs;
    static ClickHouseMetrics metrics;
    static ClickHouseSpans spans;
    static KafkaProducer<String, byte[]> producer;
    static DefaultKafkaProducerFactory<String, String> templateFactory;
    static KafkaTemplate<String, String> template;

    @BeforeAll static void start() throws Exception {
        ch = new GenericContainer<>("clickhouse/clickhouse-server:25.3.3.42").withEnv("CLICKHOUSE_PASSWORD", PASSWORD)
            .withExposedPorts(8123).waitingFor(Wait.forHttp("/ping"));
        broker = new KafkaContainer("apache/kafka:4.0.0");
        ch.start(); broker.start();
        for (String ddl : List.of("001_logs.sql", "002_metrics.sql", "003_spans.sql", "004_v1_indexes_and_rollups.sql")) {
            ch.copyFileToContainer(MountableFile.forHostPath(Path.of("../deploy/clickhouse", ddl).toAbsolutePath()), "/tmp/ddl.sql");
            var result = ch.execInContainer("sh", "-c", "clickhouse-client --password \"$CLICKHOUSE_PASSWORD\" --multiquery < /tmp/ddl.sql");
            assertThat(result.getExitCode()).as(ddl + result.getStderr()).isZero();
        }
        try (var admin = Admin.create(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers()))) {
            var topics = new ArrayList<NewTopic>();
            for (String name : List.of(TOPICS.logTopic(), TOPICS.metricTopic(), TOPICS.spanTopic())) {
                topics.add(new NewTopic(name, 1, (short) 1)); topics.add(new NewTopic(name + ".invalid", 1, (short) 1));
            }
            admin.createTopics(topics).all().get();
        }
        http = new ClickHouseV2(new TelemetryProperties(URI.create("http://" + ch.getHost() + ":" + ch.getMappedPort(8123)), "default", PASSWORD), new StorageAdmission());
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        logs = new ClickHouseLogs(http, JSON); metrics = new ClickHouseMetrics(http, JSON); spans = new ClickHouseSpans(http, JSON, validator);
        templateFactory = new DefaultKafkaProducerFactory<>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(),
            "acks", "all"), new StringSerializer(), new StringSerializer());
        template = new KafkaTemplate<>(templateFactory);
        consumer = new OtlpConsumer(new KafkaBatches(template, JSON), new OtlpDecoder(JSON), TOPICS, new LogIngestion(validator),
            new MetricIngestion(validator), new SpanIngestion(validator), logs, metrics, spans);
        producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(), "acks", "all"),
            new StringSerializer(), new ByteArraySerializer());
    }

    @AfterAll static void stop() {
        if (producer != null) producer.close(Duration.ofSeconds(5));
        if (template != null) template.destroy();
        // The template does not own a caller-supplied factory, so its lazy producer must be closed here.
        if (templateFactory != null) templateFactory.destroy();
        if (http != null) http.close();
        if (broker != null) broker.stop();
        if (ch != null) ch.stop();
    }

    static Resource resource(String service) {
        return Resource.newBuilder().addAttributes(attr("service.name", service)).addAttributes(attr("service.instance.id", "i-1")).build();
    }
    static KeyValue attr(String key, String value) { return KeyValue.newBuilder().setKey(key).setValue(AnyValue.newBuilder().setStringValue(value)).build(); }
    static long nanos(Instant t) { return t.getEpochSecond() * 1_000_000_000L + t.getNano(); }

    /** Produces the payload to Kafka and hands the consumed record to the listener method, as the container would. */
    static List<ConsumerRecord<String, byte[]>> roundTrip(String topic, byte[] payload) throws Exception {
        producer.send(new ProducerRecord<>(topic, "k", payload)).get();
        try (var reader = new KafkaConsumer<String, byte[]>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(),
                "group.id", "it-" + UUID.randomUUID(), "auto.offset.reset", "earliest"), new StringDeserializer(), new ByteArrayDeserializer())) {
            var partition = new TopicPartition(topic, 0);
            reader.assign(List.of(partition));
            var out = new ArrayList<ConsumerRecord<String, byte[]>>();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (out.isEmpty() && System.nanoTime() < deadline) reader.poll(Duration.ofSeconds(1)).forEach(out::add);
            assertThat(out).isNotEmpty();
            return List.of(out.getLast());
        }
    }

    static Map<String, String> invalid(String topic) {
        var result = new TreeMap<String, String>();
        try (var reader = new KafkaConsumer<String, String>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(),
                "group.id", "it-" + UUID.randomUUID(), "auto.offset.reset", "earliest"), new StringDeserializer(), new StringDeserializer())) {
            reader.assign(List.of(new TopicPartition(topic + ".invalid", 0)));
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                reader.poll(Duration.ofSeconds(1)).forEach(r -> {
                    try { result.put(r.key(), JSON.readTree(r.value()).path("reason").asText()); } catch (Exception e) { throw new IllegalStateException(e); }
                });
            }
        }
        return result;
    }

    String scalar(String sql) { return http.query(sql + " FORMAT TabSeparatedRaw", Map.of()).trim(); }

    @Test void missingServiceInstanceIdFallsBackToTheKubernetesPodForRealStorage() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(20);
        String service = "no-instance-it";
        var resource = Resource.newBuilder().addAttributes(attr("service.name", service))
                .addAttributes(attr("k8s.pod.name", "orders-pod-7")).build();
        var record = LogRecord.newBuilder().setTimeUnixNano(nanos(now)).setSeverityNumberValue(17)
                .setBody(AnyValue.newBuilder().setStringValue("pod identity"));
        byte[] payload = ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource)
                .addScopeLogs(ScopeLogs.newBuilder().addLogRecords(record))).build().toByteArray();
        consumer.logs(roundTrip(TOPICS.logTopic(), payload));
        assertThat(scalar("SELECT count() FROM logs FINAL WHERE service='" + service + "' AND instance='orders-pod-7'")).isEqualTo("1");
    }

    @Test void validLogsSpansAndMetricsLandWhileEachInvalidItemIsQuarantinedWithItsReason() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(30);
        String service = "iso-it";

        var okLog = LogRecord.newBuilder().setTimeUnixNano(nanos(now)).setSeverityNumberValue(17).setBody(AnyValue.newBuilder().setStringValue("ok"));
        var badLog = LogRecord.newBuilder().setTimeUnixNano(nanos(now.plusMillis(1))).setBody(AnyValue.newBuilder().setStringValue("no severity"));
        var logPayload = ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource(service))
            .addScopeLogs(ScopeLogs.newBuilder().addLogRecords(okLog).addLogRecords(badLog).addLogRecords(okLog.clone().setTimeUnixNano(nanos(now.plusMillis(2))))))
            .build().toByteArray();
        consumer.logs(roundTrip(TOPICS.logTopic(), logPayload));

        byte[] trace = new byte[16]; Arrays.fill(trace, (byte) 7);
        java.util.function.BiFunction<Integer, Integer, Span.Builder> span = (id, kind) -> Span.newBuilder().setTraceId(ByteString.copyFrom(trace))
            .setSpanId(ByteString.copyFrom(new byte[]{1, 2, 3, 4, 5, 6, 7, (byte) (int) id})).setName("s" + id).setKindValue(kind)
            .setStartTimeUnixNano(nanos(now)).setEndTimeUnixNano(nanos(now) + 1_000_000);
        var spanPayload = ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder().setResource(resource(service))
            .addScopeSpans(ScopeSpans.newBuilder().addSpans(span.apply(1, 2)).addSpans(span.apply(2, 99)).addSpans(span.apply(3, 3)))).build().toByteArray();
        consumer.spans(roundTrip(TOPICS.spanTopic(), spanPayload));

        // Two cumulative Counter points inside one millisecond (sub-millisecond apart) plus one later point, a good and an overlong-label gauge.
        long base = nanos(now);
        var counter = Metric.newBuilder().setName("requests_total").setUnit("1").setSum(Sum.newBuilder().setIsMonotonic(true).setAggregationTemporalityValue(2)
            .addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(base + 100_000).setAsInt(5))
            .addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(base + 600_000).setAsInt(7))
            .addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(base + 10_000_000_000L).setAsInt(10)));
        var gauge = Gauge.newBuilder()
            .addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(base).setAsInt(1).addAttributes(attr("route", "/ok")))
            .addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(base).setAsInt(2).addAttributes(attr("route", "x".repeat(513))));
        var metricPayload = ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource(service))
            .addScopeMetrics(ScopeMetrics.newBuilder().addMetrics(counter).addMetrics(Metric.newBuilder().setName("load").setUnit("1").setGauge(gauge)))).build().toByteArray();
        consumer.metrics(roundTrip(TOPICS.metricTopic(), metricPayload));

        assertThat(scalar("SELECT count() FROM logs FINAL WHERE service='" + service + "'")).isEqualTo("2");
        assertThat(scalar("SELECT count() FROM spans FINAL WHERE service='" + service + "'")).isEqualTo("2");
        assertThat(scalar("SELECT count() FROM metrics FINAL WHERE service='" + service + "' AND name='load'")).isEqualTo("1");
        assertThat(scalar("SELECT count() FROM metrics FINAL WHERE service='" + service + "' AND name='requests_total'")).isEqualTo("3");

        assertThat(invalid(TOPICS.logTopic())).containsValue("OTLP_SEVERITY_INVALID").hasSize(1);
        assertThat(invalid(TOPICS.spanTopic())).containsValue("OTLP_SPAN_KIND_INVALID").hasSize(1);
        assertThat(invalid(TOPICS.metricTopic())).containsValue("OTLP_ATTRIBUTES_TOO_LARGE").hasSize(1);

        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        var queries = new MetricQueries(metrics, validator);
        var window = new MetricQuery(service, "requests_total", MetricKind.COUNTER, null, now.minusSeconds(60), now.plusSeconds(60), MetricAggregation.RAW, 60, 100);
        var change = queries.counterChanges(window).getFirst();
        assertThat(change.samples()).isEqualTo(2);
        assertThat(change.increase()).isEqualTo(3.0);
        assertThat(change.rate()).isNotNull();
    }
}

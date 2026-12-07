package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.logs.LogStore;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.metrics.MetricStore;
import io.rcagent.telemetry.storage.ClickHouseTransport;
import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;
import io.rcagent.telemetry.traces.ClickHouseSpans;
import io.rcagent.telemetry.traces.SpanStore;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.logs.v1.LogRecord;
import io.opentelemetry.proto.logs.v1.ResourceLogs;
import io.opentelemetry.proto.logs.v1.ScopeLogs;
import io.opentelemetry.proto.resource.v1.Resource;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.event.ConsumerPausedEvent;
import org.springframework.kafka.event.ConsumerResumedEvent;
import org.springframework.kafka.event.KafkaEvent;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Disposable Kafka + ClickHouse with the production listener factory, OTLP listeners, backpressure gate and scheduled probe.
 * The only test seam is a delay wrapper around the real ClickHouse writer; no container is stopped and no fault is injected.
 */
class WriteBackpressureKafkaIT {
    static final String PASSWORD = "it-" + UUID.randomUUID();
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    static final OtlpProperties TOPICS = new OtlpProperties("it.bp.logs", "it.bp.metrics", "it.bp.spans");
    static final String LOG_GROUP = "rcagent-otlp-logs-v1";
    static final String SERVICE = "bp-kafka";
    static final int REQUESTS = 48, LOGS_PER_REQUEST = 5, SLOW_INSERTS = 3;
    static final long SLOW_MILLIS = 2500; // above the production 2s threshold in WriteBackpressureConfiguration
    static final List<String> events = new CopyOnWriteArrayList<>();
    static final AtomicInteger inserts = new AtomicInteger();
    static GenericContainer<?> ch;
    static KafkaContainer broker;

    @org.junit.jupiter.api.BeforeEach void reset() { inserts.set(0); events.clear(); }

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
    }

    @AfterAll static void stop() {
        if (broker != null) broker.stop();
        if (ch != null) ch.stop();
    }

    /** Real ClickHouseV2 insert, delayed for the first SLOW_INSERTS calls only. */
    static ClickHouseTransport slowFirst(ClickHouseV2 real) {
        return new ClickHouseTransport() {
            @Override public String query(String sql, Map<String, String> parameters) { return real.query(sql, parameters); }
            @Override public void insertRows(String table, String columns, List<String> rows) {
                if (inserts.incrementAndGet() <= SLOW_INSERTS) {
                    try { Thread.sleep(SLOW_MILLIS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                real.insertRows(table, columns, rows);
            }
        };
    }

    // Deliberately not @Configuration: the production @SpringBootApplication scan also covers test classes in io.rcagent,
    // and a scanned LogStore bean here would break ApplicationWiringTest. Registered explicitly below instead.
    @EnableKafka
    @EnableScheduling
    @Import({TelemetryKafkaConfiguration.class, WriteBackpressureConfiguration.class, OtlpConsumer.class})
    static class Wiring {
        @Bean KafkaProperties kafkaProperties() {
            var properties = new KafkaProperties();
            properties.setBootstrapServers(List.of(broker.getBootstrapServers()));
            properties.getConsumer().setAutoOffsetReset("earliest");
            return properties;
        }
        @Bean KafkaAdmin kafkaAdmin() { return new KafkaAdmin(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBootstrapServers())); }
        @Bean KafkaTemplate<String, String> kafkaTemplate() {
            return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(), "acks", "all"),
                new StringSerializer(), new StringSerializer()));
        }
        @Bean OtlpProperties otlpProperties() { return TOPICS; }
        @Bean ClickHouseV2 clickHouseV2() {
            return new ClickHouseV2(new TelemetryProperties(URI.create("http://" + ch.getHost() + ":" + ch.getMappedPort(8123)), "default", PASSWORD), new StorageAdmission());
        }
        @Bean Validator validator() { return Validation.buildDefaultValidatorFactory().getValidator(); }
        @Bean OtlpDecoder otlpDecoder() { return new OtlpDecoder(JSON); }
        @Bean KafkaBatches kafkaBatches(KafkaTemplate<String, String> template) { return new KafkaBatches(template, JSON); }
        @Bean LogIngestion logIngestion(Validator validator) { return new LogIngestion(validator); }
        @Bean MetricIngestion metricIngestion(Validator validator) { return new MetricIngestion(validator); }
        @Bean SpanIngestion spanIngestion(Validator validator) { return new SpanIngestion(validator); }
        @Bean IngestionWatermark ingestionWatermark() { return new InMemoryIngestionWatermark(); }
        @Bean OtlpRebalanceListener otlpRebalanceListener(OtlpProperties topics, IngestionWatermark watermark) { return new OtlpRebalanceListener(topics, watermark); }
        @Bean LogStore logStore(ClickHouseV2 real) { return new ClickHouseLogs(slowFirst(real), JSON); }
        @Bean ClickHouseMetrics metricStore(ClickHouseV2 real) { return new ClickHouseMetrics(real, JSON); }
        @Bean SpanStore spanStore(ClickHouseV2 real, Validator validator) { return new ClickHouseSpans(real, JSON, validator); }
        @Bean ApplicationListener<KafkaEvent> pauseEvents() {
            return event -> {
                if (!(event instanceof ConsumerPausedEvent) && !(event instanceof ConsumerResumedEvent)) return;
                events.add(event.getClass().getSimpleName() + ":" + event.getSource(MessageListenerContainer.class).getGroupId());
            };
        }
    }

    static byte[] request(Instant first, int request) { return request(SERVICE, first, request); }

    static byte[] request(String service, Instant first, int request) {
        var scope = ScopeLogs.newBuilder();
        for (int i = 0; i < LOGS_PER_REQUEST; i++) {
            Instant t = first.plusMillis((long) request * LOGS_PER_REQUEST + i);
            scope.addLogRecords(LogRecord.newBuilder().setTimeUnixNano(t.getEpochSecond() * 1_000_000_000L + t.getNano()).setSeverityNumberValue(17)
                .setBody(AnyValue.newBuilder().setStringValue("request " + request + " row " + i)));
        }
        var resource = Resource.newBuilder()
            .addAttributes(KeyValue.newBuilder().setKey("service.name").setValue(AnyValue.newBuilder().setStringValue(service)))
            .addAttributes(KeyValue.newBuilder().setKey("service.instance.id").setValue(AnyValue.newBuilder().setStringValue("i-1"))).build();
        return ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource).addScopeLogs(scope)).build().toByteArray();
    }

    static void await(String what, Duration timeout, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as(what + "; events=" + events + ", inserts=" + inserts.get()).isLessThan(deadline);
            Thread.sleep(200);
        }
    }

    @Test void slowRealWritesPauseTheRealListenerContainerThenResumeAndEveryRecordIsStoredExactlyOnce() throws Exception {
        int expected = REQUESTS * LOGS_PER_REQUEST;
        Instant first = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(60);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("it", Map.of(
                "rcagent.otlp.log-topic", TOPICS.logTopic(), "rcagent.otlp.metric-topic", TOPICS.metricTopic(), "rcagent.otlp.span-topic", TOPICS.spanTopic())));
            context.register(Wiring.class);
            context.refresh();
            var registry = context.getBean(KafkaListenerEndpointRegistry.class);
            // The gate pauses every registered OTLP container at its first slow write, but a container that
            // has not started yet emits no pause event and then misses that single pause. Wait for every
            // OTLP container to be running and assigned before producing, so the first pause is observable.
            await("all OTLP listener containers running", Duration.ofSeconds(60),
                () -> registry.getListenerContainers().stream()
                    .filter(c -> c.getGroupId() != null && c.getGroupId().startsWith("rcagent-otlp-"))
                    .allMatch(MessageListenerContainer::isRunning));
            await("all OTLP listener containers assigned", Duration.ofSeconds(60),
                () -> registry.getListenerContainers().stream()
                    .filter(c -> c.getGroupId() != null && c.getGroupId().startsWith("rcagent-otlp-"))
                    .allMatch(c -> c instanceof org.springframework.kafka.listener.ConcurrentMessageListenerContainer<?, ?> cc
                        && cc.getAssignedPartitions() != null && !cc.getAssignedPartitions().isEmpty()));
            var clickhouse = context.getBean(ClickHouseV2.class);
            var gate = context.getBean(WriteBackpressure.class);
            var logs = registry.getListenerContainers().stream()
                .filter(c -> LOG_GROUP.equals(c.getGroupId())).findFirst().orElseThrow();
            java.util.function.Function<String, Long> scalar = sql -> Long.parseLong(clickhouse.query(sql + " FORMAT TabSeparatedRaw", Map.of()).trim());

            try (var producer = new KafkaProducer<String, byte[]>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(), "acks", "all"),
                    new StringSerializer(), new ByteArraySerializer())) {
                for (int i = 0; i < REQUESTS; i++) producer.send(new ProducerRecord<>(TOPICS.logTopic(), "k" + i, request(first, i))).get();
            }

            String paused = "ConsumerPausedEvent:" + LOG_GROUP, resumed = "ConsumerResumedEvent:" + LOG_GROUP;
            await("real log listener container paused", Duration.ofSeconds(60), () -> events.contains(paused));
            await("real log listener container resumed after pause", Duration.ofSeconds(60),
                () -> events.lastIndexOf(resumed) > events.indexOf(paused));
            String count = "SELECT count() FROM logs WHERE service='" + SERVICE + "'"; // no FINAL: duplicates must not exist at all
            await("every record stored", Duration.ofSeconds(90), () -> scalar.apply(count) >= expected);
            Thread.sleep(3000); // a late redelivery would show up as extra rows

            assertThat(scalar.apply(count)).isEqualTo(expected);
            assertThat(scalar.apply("SELECT uniqExact(eventId) FROM logs WHERE service='" + SERVICE + "'")).isEqualTo(expected);
            // One poll per signal is one insert, so the exact insert count depends on poll batching; the pause event
            // and the exactly-once row count above are the observable contract.
            assertThat(inserts.get()).isPositive();
            // The third delayed insert can pause again while the first resume is being observed; wait for the gate
            // and the real container to settle open after the last slow write.
            await("backpressure gate and listener settle open", Duration.ofSeconds(30),
                    () -> !gate.paused() && !logs.isPauseRequested());
            assertThat(gate.paused()).isFalse();
            assertThat(logs.isPauseRequested()).isFalse();
        }
    }

    /** Healthy writes with the production 8-permit budget and 6 consumer threads never look like storage failure. */
    @Test void healthyParallelWritesAcrossAllPartitionsNeverPauseAConsumer() throws Exception {
        inserts.set(1_000_000);
        String service = "bp-kafka-healthy";
        int expected = REQUESTS * LOGS_PER_REQUEST;
        Instant first = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(120);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("it", Map.of(
                "rcagent.otlp.log-topic", TOPICS.logTopic(), "rcagent.otlp.metric-topic", TOPICS.metricTopic(), "rcagent.otlp.span-topic", TOPICS.spanTopic())));
            context.register(Wiring.class);
            context.refresh();
            var registry = context.getBean(KafkaListenerEndpointRegistry.class);
            await("all OTLP listener containers running", Duration.ofSeconds(60),
                () -> registry.getListenerContainers().stream()
                    .filter(c -> c.getGroupId() != null && c.getGroupId().startsWith("rcagent-otlp-"))
                    .allMatch(MessageListenerContainer::isRunning));
            await("all OTLP listener containers assigned", Duration.ofSeconds(60),
                () -> registry.getListenerContainers().stream()
                    .filter(c -> c.getGroupId() != null && c.getGroupId().startsWith("rcagent-otlp-"))
                    .allMatch(c -> c instanceof org.springframework.kafka.listener.ConcurrentMessageListenerContainer<?, ?> cc
                        && cc.getAssignedPartitions() != null && !cc.getAssignedPartitions().isEmpty()));
            var clickhouse = context.getBean(ClickHouseV2.class);
            var gate = context.getBean(WriteBackpressure.class);
            try (var producer = new KafkaProducer<String, byte[]>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(), "acks", "all"),
                    new StringSerializer(), new ByteArraySerializer())) {
                for (int i = 0; i < REQUESTS; i++) producer.send(new ProducerRecord<>(TOPICS.logTopic(), "k" + i, request(service, first, i))).get();
            }
            String count = "SELECT count() FROM logs WHERE service='" + service + "'";
            java.util.function.Function<String, Long> scalar = sql -> Long.parseLong(clickhouse.query(sql + " FORMAT TabSeparatedRaw", Map.of()).trim());
            await("every record stored without a pause", Duration.ofSeconds(90), () -> scalar.apply(count) >= expected);
            Thread.sleep(2500);
            assertThat(events).noneMatch(event -> event.startsWith("ConsumerPausedEvent:"));
            assertThat(gate.paused()).isFalse();
        }
    }
}

package io.rcagent.telemetry.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Real Redis + Kafka: two replicas share one watermark view. Partition ownership moves on rebalance, but neither the
 * revoked owner nor an idle partition can freeze coverage.
 */
class IngestionWatermarkRedisIT {
    static final String TOPIC = "it.watermark.logs";
    static final OtlpProperties TOPICS = new OtlpProperties(TOPIC, "it.watermark.metrics", "it.watermark.spans");
    static final ObjectMapper JSON = new ObjectMapper();
    static final Instant START = Instant.now().minusSeconds(120);
    static GenericContainer<?> redis;
    static KafkaContainer broker;
    static LettuceConnectionFactory connections;
    static StringRedisTemplate template;
    static RedisIngestionWatermark replicaA;
    static RedisIngestionWatermark replicaB;

    @BeforeAll static void start() throws Exception {
        redis = new GenericContainer<>("redis:7.4.2-alpine").withExposedPorts(6379)
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
        broker = new KafkaContainer("apache/kafka:4.0.0");
        redis.start(); broker.start();
        connections = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(6379));
        connections.afterPropertiesSet();
        template = new StringRedisTemplate(connections);
        replicaA = new RedisIngestionWatermark(template, JSON, Duration.ofHours(1), Duration.ofMinutes(2));
        replicaB = new RedisIngestionWatermark(template, JSON, Duration.ofHours(1), Duration.ofMinutes(2));
        try (var admin = Admin.create(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 2, (short) 1))).all().get();
        }
    }

    @BeforeEach void clearWatermarks() {
        template.delete(List.of("rcagent:watermark:logs", "rcagent:watermark:metrics", "rcagent:watermark:traces"));
    }

    @AfterAll static void stop() {
        if (connections != null) connections.destroy();
        if (broker != null) broker.stop();
        if (redis != null) redis.stop();
    }

    @Test void idleCaughtUpPartitionIsCoveredWhileRealLagIsNot() {
        String idle = "idle-" + UUID.randomUUID();
        replicaA.heartbeat(IngestionWatermark.Signal.LOGS, idle, 0L);
        assertThat(replicaB.covers(IngestionWatermark.Signal.LOGS, Instant.now().minusSeconds(5))).isTrue();

        String lagging = "lagging-" + UUID.randomUUID();
        replicaA.heartbeat(IngestionWatermark.Signal.LOGS, lagging, 23L);
        assertThat(replicaB.covers(IngestionWatermark.Signal.LOGS, Instant.now().minusSeconds(5))).isFalse();
    }

    @Test void replicasShareStoredWatermarkAndHandoffKeepsIt() {
        String partition = "shared-" + UUID.randomUUID();
        Instant stored = START.plusSeconds(30);
        replicaA.advance(IngestionWatermark.Signal.METRICS, partition, stored);
        assertThat(replicaB.covers(IngestionWatermark.Signal.METRICS, stored)).isTrue();

        replicaA.handoff(IngestionWatermark.Signal.METRICS, partition);
        assertThat(replicaB.covers(IngestionWatermark.Signal.METRICS, stored)).isTrue();
        assertThat(replicaB.snapshot(IngestionWatermark.Signal.METRICS).get(partition).consumerLag()).isNull();

        replicaB.advance(IngestionWatermark.Signal.METRICS, partition, stored.plusSeconds(10));
        assertThat(replicaA.snapshot(IngestionWatermark.Signal.METRICS).get(partition).maxObservedEpochMs())
                .isEqualTo(stored.plusSeconds(10).toEpochMilli());
    }

    @Test void rebalanceMovesPartitionsWithoutFreezingEitherReplicasView() throws Exception {
        var listenerA = new OtlpRebalanceListener(TOPICS, replicaA);
        var listenerB = new OtlpRebalanceListener(TOPICS, replicaB);
        String group = "it-watermark-" + UUID.randomUUID();
        try (var a = consumer(group); var b = consumer(group);
             var producer = producer()) {
            a.subscribe(List.of(TOPIC), listenerA);
            var first = produce(producer, 1);
            consume(a, replicaA, first, Duration.ofSeconds(30));

            b.subscribe(List.of(TOPIC), listenerB);
            // Eager rebalance: A must poll once to process revocation, B polls to receive its share.
            awaitAssignments(a, b, Duration.ofSeconds(30));
            var second = produce(producer, 2);
            consume(a, replicaA, second, Duration.ofSeconds(30));
            consume(b, replicaB, second, Duration.ofSeconds(30));

            Instant end = second.values().stream().max(Instant::compareTo).orElseThrow();
            var viewA = replicaA.snapshot(IngestionWatermark.Signal.LOGS);
            var viewB = replicaB.snapshot(IngestionWatermark.Signal.LOGS);
            assertThat(viewA.keySet()).containsExactlyInAnyOrder(TOPIC + "-0", TOPIC + "-1");
            assertThat(viewB.keySet()).containsExactlyInAnyOrderElementsOf(viewA.keySet());
            for (int partition = 0; partition < 2; partition++) {
                String key = TOPIC + "-" + partition;
                assertThat(viewA.get(key).maxObservedEpochMs()).as(key).isGreaterThanOrEqualTo(second.get(partition).toEpochMilli());
                replicaA.heartbeat(IngestionWatermark.Signal.LOGS, key, 0L);
                replicaB.heartbeat(IngestionWatermark.Signal.LOGS, key, 0L);
            }
            // Both replicas share the durable watermarks and can prove caught-up coverage after the handoff.
            assertThat(replicaA.covers(IngestionWatermark.Signal.LOGS, end)).isTrue();
            assertThat(replicaB.covers(IngestionWatermark.Signal.LOGS, end)).isTrue();
            assertThat(replicaB.snapshot(IngestionWatermark.Signal.LOGS)).isEqualTo(replicaA.snapshot(IngestionWatermark.Signal.LOGS));
        }
    }

    private static KafkaConsumer<String, byte[]> consumer(String group) {
        var properties = new HashMap<String, Object>();
        properties.put("bootstrap.servers", broker.getBootstrapServers());
        properties.put("group.id", group);
        properties.put("auto.offset.reset", "earliest");
        properties.put("enable.auto.commit", "false");
        properties.put("key.deserializer", StringDeserializer.class);
        properties.put("value.deserializer", org.apache.kafka.common.serialization.ByteArrayDeserializer.class);
        properties.put("session.timeout.ms", "6000");
        properties.put("heartbeat.interval.ms", "1000");
        return new KafkaConsumer<>(properties);
    }

    private static KafkaProducer<String, byte[]> producer() {
        return new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", broker.getBootstrapServers(),
                "acks", "all"), new StringSerializer(), new ByteArraySerializer());
    }

    /** Produces one record per partition; returns partition -> event time. */
    private static Map<Integer, Instant> produce(KafkaProducer<String, byte[]> producer, int round) throws Exception {
        var times = new HashMap<Integer, Instant>();
        for (int partition = 0; partition < 2; partition++) {
            Instant time = START.plusSeconds(20L * round + 5L * partition).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            times.put(partition, time);
            producer.send(new ProducerRecord<>(TOPIC, partition, "k",
                    Long.toString(time.toEpochMilli()).getBytes(StandardCharsets.UTF_8))).get();
        }
        return times;
    }

    private static void consume(KafkaConsumer<String, byte[]> consumer, RedisIngestionWatermark watermark,
                                Map<Integer, Instant> expected, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        var latest = new HashMap<Integer, Instant>();
        while (System.nanoTime() < deadline) {
            var records = consumer.poll(Duration.ofMillis(500));
            for (var record : records) {
                var time = Instant.ofEpochMilli(Long.parseLong(new String(record.value(), StandardCharsets.UTF_8)));
                String key = record.topic() + "-" + record.partition();
                watermark.advance(IngestionWatermark.Signal.LOGS, key, time);
                watermark.heartbeat(IngestionWatermark.Signal.LOGS, key, 0L);
                latest.merge(record.partition(), time, (left, right) -> left.isAfter(right) ? left : right);
            }
            for (var partition : consumer.assignment()) {
                Long lag = consumer.currentLag(partition).isPresent() ? consumer.currentLag(partition).getAsLong() : null;
                watermark.heartbeat(IngestionWatermark.Signal.LOGS, partition.topic() + "-" + partition.partition(), lag);
            }
            consumer.commitSync();
            var assignment = consumer.assignment();
            if (!assignment.isEmpty() && assignment.stream().allMatch(partition ->
                    expected.containsKey(partition.partition())
                            && latest.getOrDefault(partition.partition(), Instant.MIN).compareTo(expected.get(partition.partition())) >= 0)) {
                return;
            }
        }
        throw new AssertionError("Expected records were not consumed by " + consumer.groupMetadata().groupId()
                + "; assignment=" + consumer.assignment() + ", latest=" + latest);
    }

    private static void awaitAssignments(KafkaConsumer<String, byte[]> a, KafkaConsumer<String, byte[]> b, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            a.poll(Duration.ofMillis(300));
            b.poll(Duration.ofMillis(300));
            if (a.assignment().size() == 1 && b.assignment().size() == 1) return;
        }
        throw new AssertionError("Rebalance did not distribute two partitions across both consumers: "
                + a.assignment() + " / " + b.assignment());
    }
}

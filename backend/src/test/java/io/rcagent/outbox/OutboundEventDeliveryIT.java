package io.rcagent.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * A local stand-in HTTP endpoint proves retry/event-id behavior; real PostgreSQL proves the claim
 * commit is visible while the HTTP request is in flight and that no transaction holds the row lock.
 */
@Testcontainers
class OutboundEventDeliveryIT {
    static final String TOKEN = "a".repeat(32);

    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:0.8.0-pg17")
                            .asCompatibleSubstituteFor("postgres"));

    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean
        HikariDataSource dataSource() {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(pg.getJdbcUrl());
            ds.setUsername(pg.getUsername());
            ds.setPassword(pg.getPassword());
            return ds;
        }

        @Bean
        DataSourceTransactionManager transactions(HikariDataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        SqlSessionTemplate session(HikariDataSource ds) throws Exception {
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(new ClassPathResource("mappers/OutboundEventMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }

        @Bean
        ObjectMapper json() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        OutboundEventRecorder recorder(SqlSessionTemplate session, ObjectMapper json) {
            return new MyBatisOutboundEventRecorder(
                    session.getMapper(OutboundEventMapper.class), json);
        }

        @Bean
        OutboundEventStore store(SqlSessionTemplate session) {
            return new OutboundEventStore(session.getMapper(OutboundEventMapper.class));
        }

        @Bean
        OutboundEventService service(OutboundEventStore store, ObjectMapper json) {
            return new OutboundEventService(store, json);
        }

        @Bean
        TransactionTemplate transactionTemplate(DataSourceTransactionManager transactions) {
            return new TransactionTemplate(transactions);
        }
    }

    record Observation(UUID eventId, String state, boolean lockAvailable, String error) {}

    AnnotationConfigApplicationContext ctx;
    JdbcTemplate db;
    TransactionTemplate template;
    OutboundEventRecorder recorder;
    OutboundEventStore store;
    OutboundEventService service;
    ObjectMapper json;
    HttpServer server;
    String url;
    String routedUrl;
    volatile boolean down;
    volatile int responseStatus = 200;
    volatile String responseBody;
    final List<UUID> receivedIds = new CopyOnWriteArrayList<>();
    final List<JsonNode> receivedEvents = new CopyOnWriteArrayList<>();
    final List<UUID> routedIds = new CopyOnWriteArrayList<>();
    final List<JsonNode> routedEvents = new CopyOnWriteArrayList<>();
    final List<Observation> observations = new CopyOnWriteArrayList<>();
    final UUID task = UUID.randomUUID();

    @BeforeEach
    void setup() throws Exception {
        ctx = new AnnotationConfigApplicationContext(Config.class);
        var ds = ctx.getBean(HikariDataSource.class);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE outbound_event CASCADE");
        template = ctx.getBean(TransactionTemplate.class);
        recorder = ctx.getBean(OutboundEventRecorder.class);
        store = ctx.getBean(OutboundEventStore.class);
        service = ctx.getBean(OutboundEventService.class);
        json = ctx.getBean(ObjectMapper.class);
        down = false;
        responseStatus = 200;
        responseBody = "{\"eventId\":\"synthetic\",\"status\":\"ACCEPTED\"}";
        receivedIds.clear();
        receivedEvents.clear();
        routedIds.clear();
        routedEvents.clear();
        observations.clear();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hooks/outbound", this::handle);
        server.createContext("/hooks/routed", this::handleRouted);
        server.setExecutor(Executors.newFixedThreadPool(2));
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hooks/outbound";
        routedUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/hooks/routed";
    }

    @AfterEach
    void close() {
        if (server != null) server.stop(0);
        if (ctx != null) ctx.close();
    }

    @Test
    void transientFailureBacksOffThenDeliversTheSameEventId() {
        UUID eventId = seed("REPORT_PUBLISHED");
        var properties = properties(3, 500, 2.0, 4000);
        var worker = worker(properties);
        down = true;

        assertThat(worker.drain()).isOne();
        assertThat(state(eventId)).isEqualTo("PENDING");
        assertThat(attempts(eventId)).isEqualTo(1);
        assertThat(lastError(eventId)).contains("OUTBOUND");
        assertThat(pendingDelayMillis(eventId)).isBetween(200.0, 1500.0);
        assertThat(worker.drain()).as("backoff not elapsed").isZero();

        forceDue(eventId);
        assertThat(worker.drain()).isOne();
        assertThat(attempts(eventId)).isEqualTo(2);
        assertThat(pendingDelayMillis(eventId)).isBetween(500.0, 2600.0);

        down = false;
        forceDue(eventId);
        assertThat(worker.drain()).isOne();

        assertThat(state(eventId)).isEqualTo("DELIVERED");
        assertThat(attempts(eventId)).isEqualTo(3);
        assertThat(
                        db.queryForObject(
                                "SELECT delivered_at IS NOT NULL FROM outbound_event WHERE event_id=?",
                                Boolean.class,
                                eventId))
                .isTrue();
        assertThat(receivedIds).hasSize(3).containsOnly(eventId);
        assertThat(receivedEvents.getFirst().path("eventType").asText())
                .isEqualTo("REPORT_PUBLISHED");
        assertThat(receivedEvents.getFirst().path("aggregateType").asText())
                .isEqualTo("DIAGNOSIS_TASK");
        assertThat(receivedEvents.getFirst().path("payload").path("taskId").asText())
                .isEqualTo(task.toString());

        Observation delivered = observations.getLast();
        assertThat(delivered.state())
                .as("the claim transaction committed before HTTP was called")
                .isEqualTo("DELIVERING");
        assertThat(delivered.lockAvailable())
                .as("no database transaction may hold the event row lock across the HTTP call")
                .isTrue();
        assertThat(delivered.error()).isNull();
    }

    @Test
    void exhaustedAttemptsBecomeDeadAndManualRetryReusesTheSameEventId() {
        UUID eventId = seed("REMEDIATION_APPROVED");
        var worker = worker(properties(2, 50, 2.0, 200));
        down = true;

        assertThat(worker.drain()).isOne();
        forceDue(eventId);
        assertThat(worker.drain()).isOne();

        assertThat(state(eventId)).isEqualTo("DEAD");
        assertThat(attempts(eventId)).isEqualTo(2);
        var dead = service.dead(50);
        assertThat(dead).singleElement().satisfies(view -> {
            assertThat(view.eventId()).isEqualTo(eventId);
            assertThat(view.state()).isEqualTo("DEAD");
            assertThat(view.lastError()).contains("OUTBOUND");
            assertThat(view.attempts()).isEqualTo(2);
        });

        down = false;
        var revived = service.retry(eventId);
        assertThat(revived.eventId()).isEqualTo(eventId);
        assertThat(revived.state()).isEqualTo("PENDING");
        assertThat(revived.attempts()).isZero();
        assertThat(revived.lastError()).isNull();

        forceDue(eventId);
        assertThat(worker.drain()).isOne();

        assertThat(state(eventId)).isEqualTo("DELIVERED");
        assertThat(receivedIds).hasSize(3).containsOnly(eventId);
        assertThat(service.dead(50)).isEmpty();

        assertThatThrownBy(() -> service.retry(eventId))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> assertThat(failure.code()).isEqualTo("OUTBOUND_EVENT_NOT_DEAD"));
        assertThatThrownBy(() -> service.retry(UUID.randomUUID()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> assertThat(failure.code()).isEqualTo("OUTBOUND_EVENT_NOT_FOUND"));
    }

    @Test
    void any2xxAsyncAcknowledgementIsDeliveredEvenWithoutABody() {
        UUID eventId = seed("REPORT_PUBLISHED");
        responseStatus = 202;
        responseBody = null;
        var worker = worker(properties(3, 50, 2.0, 200));

        assertThat(worker.drain()).isOne();

        assertThat(state(eventId)).isEqualTo("DELIVERED");
        assertThat(receivedIds).containsExactly(eventId);
    }

    @Test
    void eventTypesCanBeRoutedToDifferentReceiversWithAGlobalFallback() {
        UUID published = seed("REPORT_PUBLISHED");
        UUID approved = seed("REMEDIATION_APPROVED");
        var properties =
                new OutboundDeliveryProperties(
                        url,
                        TOKEN,
                        Map.of("REMEDIATION_APPROVED", routedUrl),
                        3,
                        500,
                        2.0,
                        4000,
                        1000,
                        8,
                        30,
                        5);
        var worker = worker(properties);

        assertThat(worker.drain()).isEqualTo(2);

        assertThat(state(published)).isEqualTo("DELIVERED");
        assertThat(state(approved)).isEqualTo("DELIVERED");
        assertThat(receivedIds).containsExactly(published);
        assertThat(routedIds).containsExactly(approved);
        assertThat(routedEvents.getFirst().path("eventType").asText())
                .isEqualTo("REMEDIATION_APPROVED");
    }

    @Test
    void anUnconfiguredEndpointLeavesEventsPending() {
        UUID eventId = seed("REMEDIATION_REQUESTED");
        var worker = worker(properties("", "", 3, 50, 2.0, 200));

        assertThat(worker.drain()).isZero();

        assertThat(state(eventId)).isEqualTo("PENDING");
        assertThat(attempts(eventId)).isZero();
        assertThat(receivedIds).isEmpty();
    }

    private void handle(HttpExchange exchange) throws IOException {
        handle(exchange, receivedIds, receivedEvents);
    }

    private void handleRouted(HttpExchange exchange) throws IOException {
        handle(exchange, routedIds, routedEvents);
    }

    private void handle(
            HttpExchange exchange, List<UUID> ids, List<JsonNode> events) throws IOException {
        try {
            byte[] body = exchange.getRequestBody().readNBytes(65536);
            JsonNode event = json.readTree(body);
            UUID eventId = UUID.fromString(event.path("eventId").asText());
            ids.add(eventId);
            events.add(event);
            observations.add(observe(eventId));
            if (down) {
                exchange.close();
                return;
            }
            byte[] response =
                    responseBody == null ? new byte[0] : responseBody.getBytes(StandardCharsets.UTF_8);
            if (response.length > 0) {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
            }
            exchange.sendResponseHeaders(responseStatus, response.length == 0 ? -1 : response.length);
            if (response.length > 0) {
                try (var out = exchange.getResponseBody()) {
                    out.write(response);
                }
            }
        } catch (Exception failure) {
            observations.add(new Observation(null, null, false, failure.getClass().getSimpleName()));
            exchange.close();
        }
    }

    private Observation observe(UUID eventId) {
        try {
            String state =
                    template.execute(
                            status -> {
                                db.execute("SET LOCAL lock_timeout='250ms'");
                                String current =
                                        db.queryForObject(
                                                "SELECT state FROM outbound_event WHERE event_id=?"
                                                        + " FOR UPDATE",
                                                String.class,
                                                eventId);
                                status.setRollbackOnly();
                                return current;
                            });
            return new Observation(eventId, state, true, null);
        } catch (RuntimeException locked) {
            return new Observation(eventId, null, false, locked.getClass().getSimpleName());
        }
    }

    private UUID seed(String eventType) {
        return template.execute(
                status ->
                        recorder.record(
                                "DIAGNOSIS_TASK",
                                task.toString(),
                                eventType,
                                Map.of("taskId", task.toString())));
    }

    private OutboundDeliveryWorker worker(OutboundDeliveryProperties properties) {
        return new OutboundDeliveryWorker(
                store, new HttpOutboundEventDelivery(properties, json), properties);
    }

    private OutboundDeliveryProperties properties(
            int maxAttempts, long initial, double multiplier, long maxBackoff) {
        return properties(url, TOKEN, maxAttempts, initial, multiplier, maxBackoff);
    }

    private OutboundDeliveryProperties properties(
            String endpoint,
            String token,
            int maxAttempts,
            long initial,
            double multiplier,
            long maxBackoff) {
        return new OutboundDeliveryProperties(
                endpoint, token, Map.of(), maxAttempts, initial, multiplier, maxBackoff, 1000, 8,
                30, 5);
    }

    private void forceDue(UUID eventId) {
        db.update(
                "UPDATE outbound_event SET next_attempt_at=clock_timestamp()-interval '1 second'"
                        + " WHERE event_id=?",
                eventId);
    }

    private String state(UUID eventId) {
        return db.queryForObject(
                "SELECT state FROM outbound_event WHERE event_id=?", String.class, eventId);
    }

    private int attempts(UUID eventId) {
        return db.queryForObject(
                "SELECT attempts FROM outbound_event WHERE event_id=?", Integer.class, eventId);
    }

    private String lastError(UUID eventId) {
        return db.queryForObject(
                "SELECT last_error FROM outbound_event WHERE event_id=?", String.class, eventId);
    }

    private double pendingDelayMillis(UUID eventId) {
        return db.queryForObject(
                "SELECT extract(epoch FROM (next_attempt_at-clock_timestamp()))*1000"
                        + " FROM outbound_event WHERE event_id=?",
                Double.class,
                eventId);
    }
}

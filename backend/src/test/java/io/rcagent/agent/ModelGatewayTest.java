package io.rcagent.agent;

import io.rcagent.agent.model.ModelGateway;
import io.rcagent.agent.model.RestModelTransport;
import io.rcagent.agent.model.ModelEndpoint;
import io.rcagent.agent.model.ModelProperties;
import static org.assertj.core.api.Assertions.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntFunction;

/** Stand-in HTTP gateways: no real provider and no real credential is ever used. */
class ModelGatewayTest {
    private static final String PRIMARY_MODEL = "primary-chat";
    private static final String BACKUP_MODEL = "backup-chat";
    /** Mirrors the production adapter: the body names whichever endpoint model is about to answer. */
    private static final java.util.function.Function<ModelEndpoint, String> REQUEST =
            endpoint -> "{\"model\":\"" + endpoint.model() + "\",\"messages\":[]}";

    @Test
    void retriesTransientFailuresWithExponentialBackoff() throws Exception {
        try (var server =
                new StubServer(
                        n ->
                                n <= 2
                                        ? new Reply(503, "{\"error\":\"busy\"}")
                                        : new Reply(200, "{\"ok\":true}"))) {
            var gateway = gateway(properties(server, 3, 150, 2.0, 5));
            long began = System.nanoTime();
            var reply = gateway.chat(endpoint(server, PRIMARY_MODEL), REQUEST);
            long elapsedMs = (System.nanoTime() - began) / 1_000_000;

            assertThat(reply.model()).isEqualTo(PRIMARY_MODEL);
            assertThat(reply.body()).contains("\"ok\"");
            assertThat(server.requests()).hasSize(3);
            assertThat(elapsedMs)
                    .as("jittered 150ms then 300ms backoff stays at least half of each interval")
                    .isGreaterThanOrEqualTo(200);
            assertThat(server.authorization()).containsOnly("Bearer " + "test-placeholder-primary-key");
        }
    }

    @Test
    void semanticClientErrorIsNotRetried() throws Exception {
        try (var server = new StubServer(n -> new Reply(400, "{\"error\":\"bad request\"}"))) {
            var gateway = gateway(properties(server, 3, 10, 2.0, 5));
            assertThatThrownBy(
                            () ->
                                    gateway.chat(
                                            endpoint(server, PRIMARY_MODEL), REQUEST))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("MODEL_PROVIDER_FAILED"));
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Test
    void circuitThresholdCountsFailedAttemptsAcrossRetriesAndStopsRetryingWhenOpen()
            throws Exception {
        try (var server = new StubServer(n -> new Reply(503, "{\"error\":\"down\"}"))) {
            var gateway = gateway(properties(server, 3, 10, 2.0, 2));
            assertThatThrownBy(
                            () ->
                                    gateway.chat(
                                            endpoint(server, PRIMARY_MODEL), REQUEST))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("MODEL_PROVIDER_FAILED"));
            assertThat(server.requests())
                    .as("second failed attempt opens the circuit; the third is not sent")
                    .hasSize(2);
        }
    }

    @Test
    void circuitOpensAfterConfiguredConsecutiveFailuresAndStopsCalling() throws Exception {
        try (var server = new StubServer(n -> new Reply(500, "{\"error\":\"down\"}"))) {
            var gateway = gateway(properties(server, 1, 10, 2.0, 2));
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(
                                () ->
                                        gateway.chat(
                                                endpoint(server, PRIMARY_MODEL), REQUEST))
                        .isInstanceOf(BusinessException.class);
            }
            assertThat(server.requests()).hasSize(2);
            assertThatThrownBy(
                            () ->
                                    gateway.chat(
                                            endpoint(server, PRIMARY_MODEL), REQUEST))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("MODEL_PROVIDER_FAILED"));
            assertThat(server.requests()).as("open circuit fails fast").hasSize(2);
        }
    }

    @Test
    void primaryUnavailableSwitchesToBackupAndReportsTheModelActuallyUsed() throws Exception {
        try (var primary = new StubServer(n -> new Reply(503, "{\"error\":\"down\"}"));
                var backup = new StubServer(n -> new Reply(200, "{\"ok\":true}"))) {
            var properties = properties(primary, 1, 10, 2.0, 1, backup.baseUrl());
            var gateway = gateway(properties);
            var reply = gateway.chat(endpoint(primary, PRIMARY_MODEL), REQUEST);

            assertThat(reply.model()).isEqualTo(BACKUP_MODEL);
            assertThat(reply.body()).contains("\"ok\"");
            assertThat(primary.requests()).hasSize(1);
            assertThat(backup.requests()).hasSize(1);
            var canonical = new ObjectMapper();
            assertThat(canonical.readTree(primary.bodies().getFirst()).path("model").asText())
                    .as("the primary request names the primary model")
                    .isEqualTo(PRIMARY_MODEL);
            assertThat(canonical.readTree(backup.bodies().getFirst()).path("model").asText())
                    .as("failover must not send the primary model name to the backup endpoint")
                    .isEqualTo(BACKUP_MODEL);

            // Once the primary circuit is open the next run goes straight to the backup.
            var again = gateway.chat(endpoint(primary, PRIMARY_MODEL), REQUEST);
            assertThat(again.model()).isEqualTo(BACKUP_MODEL);
            assertThat(primary.requests()).hasSize(1);
            assertThat(backup.requests()).hasSize(2);
        }
    }

    @Test
    void privateHttpGatewayIsAcceptedAndOversizedResponsesStayBounded() throws Exception {
        try (var server = new StubServer(n -> new Reply(200, "{\"ok\":true}"))) {
            var reply =
                    gateway(properties(server, 1, 10, 2.0, 5))
                            .chat(endpoint(server, PRIMARY_MODEL), REQUEST);
            assertThat(reply.model()).isEqualTo(PRIMARY_MODEL);
            assertThat(server.requests()).hasSize(1);
        }
        try (var huge = new StubServer(n -> new Reply(200, "x".repeat(300 * 1024)))) {
            assertThatThrownBy(
                            () ->
                                    gateway(properties(huge, 1, 10, 2.0, 5))
                                            .chat(endpoint(huge, PRIMARY_MODEL), REQUEST))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("MODEL_RESPONSE_LIMIT"));
        }
    }

    @Test
    void requestOverByteCapNeverReachesTheGateway() throws Exception {
        try (var server = new StubServer(n -> new Reply(200, "{\"ok\":true}"))) {
            assertThatThrownBy(
                            () ->
                                    gateway(properties(server, 1, 10, 2.0, 5))
                                            .chat(
                                                    endpoint(server, PRIMARY_MODEL),
                                                    model -> "x".repeat(1024 * 1024 + 1)))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("MODEL_REQUEST_LIMIT"));
            assertThat(server.requests()).isEmpty();
        }
    }

    @Test
    void providerBodiesAndKeysNeverLeakIntoErrorsOrLogs() throws Exception {
        var secret = "test-placeholder-never-logged-key";
        var logEvents = new ArrayList<ILoggingEvent>();
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        appender.list = logEvents;
        var root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        try {
            try (var server =
                    new StubServer(n -> new Reply(400, "{\"key\":\"" + secret + "\"}"))) {
                var properties =
                        new ModelProperties(
                                server.baseUrl(),
                                secret,
                                "",
                                "",
                                "",
                                1,
                                10,
                                2.0,
                                5,
                                30,
                                1000,
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                BigDecimal.ZERO);
                assertThatThrownBy(
                                () ->
                                        new ModelGateway(properties, new RestModelTransport(properties))
                                                .chat(
                                                        new ModelEndpoint(
                                                                server.baseUrl(),
                                                                secret,
                                                                PRIMARY_MODEL),
                                                        REQUEST))
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> {
                                    assertThat(e.getMessage()).doesNotContain(secret);
                                    assertThat(e.code()).doesNotContain(secret);
                                });
            }
        } finally {
            root.detachAppender(appender);
        }
        assertThat(logEvents).allSatisfy(e -> assertThat(e.getFormattedMessage()).doesNotContain(secret));
        assertThat(propertiesString(secret)).doesNotContain(secret);
    }

    private static String propertiesString(String key) {
        return new ModelProperties(
                        "http://primary.invalid",
                        key,
                        "http://backup.invalid",
                        key,
                        BACKUP_MODEL,
                        3,
                        10,
                        2.0,
                        5,
                        30,
                        1000,
                        BigDecimal.ONE,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO)
                .toString();
    }

    private static ModelGateway gateway(ModelProperties properties) {
        return new ModelGateway(properties, new RestModelTransport(properties));
    }

    private static ModelEndpoint endpoint(StubServer server, String model) {
        return new ModelEndpoint(server.baseUrl(), "test-placeholder-primary-key", model);
    }

    private static ModelProperties properties(
            StubServer primary, int attempts, long backoff, double multiplier, int threshold) {
        return properties(primary, attempts, backoff, multiplier, threshold, "");
    }

    private static ModelProperties properties(
            StubServer primary,
            int attempts,
            long backoff,
            double multiplier,
            int threshold,
            String backupBaseUrl) {
        return new ModelProperties(
                primary.baseUrl(),
                "test-placeholder-primary-key",
                backupBaseUrl,
                backupBaseUrl.isBlank() ? "" : "test-placeholder-backup-key",
                BACKUP_MODEL,
                attempts,
                backoff,
                multiplier,
                threshold,
                60,
                1_000_000,
                new BigDecimal("1000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO);
    }

    private record Reply(int status, String body) {}

    private static final class StubServer implements AutoCloseable {
        private final HttpServer server;
        private final List<Long> requests = new CopyOnWriteArrayList<>();
        private final List<String> authorization = new CopyOnWriteArrayList<>();
        private final List<String> bodies = new CopyOnWriteArrayList<>();

        StubServer(IntFunction<Reply> responder) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/chat/completions",
                    exchange -> {
                        requests.add(System.nanoTime());
                        var header = exchange.getRequestHeaders().getFirst("Authorization");
                        if (header != null) authorization.add(header);
                        bodies.add(
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        StandardCharsets.UTF_8));
                        var reply = responder.apply(requests.size());
                        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        try {
                            exchange.sendResponseHeaders(reply.status(), body.length);
                            try (var out = exchange.getResponseBody()) {
                                out.write(body);
                            }
                        } catch (IOException ignored) {
                            // The client may cancel an oversized body; the test already saw the cap.
                        } finally {
                            exchange.close();
                        }
                    });
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        List<Long> requests() {
            return requests;
        }

        List<String> authorization() {
            return authorization;
        }

        List<String> bodies() {
            return bodies;
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}

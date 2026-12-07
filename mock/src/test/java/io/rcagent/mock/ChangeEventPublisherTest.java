package io.rcagent.mock;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChangeEventPublisherTest {
    static final String TOKEN = "test-ingestion-token-at-least-thirty-two-characters";
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private ChangeEventPublisher publisher;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/changes/webhook", exchange -> {
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/changes/webhook");
        var config = new MockProperties(URI.create("http://localhost:4318/"), TOKEN, "control-token-at-least-thirty-two-characters", 1000, 3, true, url);
        publisher = new ChangeEventPublisher(config, new ObjectMapper().findAndRegisterModules()
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS));
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void deployAndCpuFaultsEmitRealChangeEvents() throws Exception {
        publisher.publish(new ScenarioControl.State(UUID.randomUUID(), 2, ScenarioControl.Phase.ERROR_SPIKE_BAD_DEPLOY, Instant.parse("2026-01-01T00:00:00Z")));
        publisher.publish(new ScenarioControl.State(UUID.randomUUID(), 3, ScenarioControl.Phase.CPU_THROTTLE_PRESSURE, Instant.parse("2026-01-01T00:01:00Z")));
        publisher.publish(new ScenarioControl.State(UUID.randomUUID(), 4, ScenarioControl.Phase.NORMAL, Instant.parse("2026-01-01T00:02:00Z")));

        assertThat(bodies).hasSize(2);
        assertThat(authorizations).containsOnly("Bearer " + TOKEN);
        var json = new ObjectMapper().readTree(bodies.get(0));
        assertThat(json.path("service").asText()).isEqualTo("mock-orders");
        assertThat(json.path("changeType").asText()).isEqualTo("DEPLOY");
        assertThat(json.path("versionAfter").asText()).isEqualTo("1.4.0");
        assertThat(json.path("occurredAt").asText()).startsWith("2026-01-01T00:00:00");
        assertThat(new ObjectMapper().readTree(bodies.get(1)).path("changeType").asText()).isEqualTo("K8S_EVENT");
    }
}

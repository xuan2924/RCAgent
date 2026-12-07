package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

class HttpActionDispatcherTest {
    final ObjectMapper json = new ObjectMapper();
    final UUID requestId = UUID.randomUUID();
    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();
    final String fingerprint = "a".repeat(64);
    HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void aStandardAcknowledgedPostIsDispatchedAndItsBodyBecomesTheReceipt() throws Exception {
        var seenAuthorization = new AtomicReference<String>();
        var seenBody = new AtomicReference<String>();
        String url =
                receiver(
                        200,
                        "{\"requestId\":\"" + requestId + "\",\"status\":\"APPLIED\",\"detail\":\"ok\"}",
                        seenAuthorization,
                        seenBody);
        var dispatcher = new HttpActionDispatcher(properties(url), json);

        var result = dispatcher.dispatch(command());

        assertThat(result.state()).isEqualTo("DISPATCHED");
        assertThat(result.receipt()).contains("\"status\":\"APPLIED\"");
        assertThat(seenAuthorization.get()).isEqualTo("Bearer " + "t".repeat(32));
        var sent = json.readTree(seenBody.get());
        assertThat(sent.path("requestId").asText()).isEqualTo(requestId.toString());
        assertThat(sent.path("taskId").asText()).isEqualTo(task.toString());
        assertThat(sent.path("runId").asText()).isEqualTo(run.toString());
        assertThat(sent.path("service").asText()).isEqualTo("orders");
        assertThat(sent.path("action").asText()).isEqualTo("EXPAND_DB_POOL");
        assertThat(sent.path("fingerprint").asText()).isEqualTo(fingerprint);
        assertThat(sent.path("parameters").path("service").asText()).isEqualTo("orders");
    }

    @Test
    void anExplicitReceiverRejectionIsFailedNotUncertain() throws Exception {
        var dispatcher =
                new HttpActionDispatcher(
                        properties(
                                receiver(
                                        409,
                                        "{\"code\":\"ALREADY_NORMAL\",\"message\":\"normal\"}",
                                        new AtomicReference<>(),
                                        new AtomicReference<>())),
                        json);

        var result = dispatcher.dispatch(command());

        assertThat(result.state()).isEqualTo("FAILED");
        assertThat(result.failure()).isEqualTo("ALREADY_NORMAL");
    }

    @Test
    void every2xxIsAnAcceptedAsyncReceiptWithoutAProprietaryEcho() throws Exception {
        for (int status : new int[] {200, 201, 202}) {
            var dispatcher =
                    new HttpActionDispatcher(
                            properties(
                                    receiver(
                                            status,
                                            "",
                                            new AtomicReference<>(),
                                            new AtomicReference<>())),
                            json);

            var result = dispatcher.dispatch(command());

            assertThat(result.state()).as("HTTP %d accepted", status).isEqualTo("DISPATCHED");
            assertThat(result.receipt()).contains("\"httpStatus\":" + status);
        }

        var foreignBody =
                new HttpActionDispatcher(
                        properties(
                                receiver(
                                        200,
                                        "{\"requestId\":\""
                                                + UUID.randomUUID()
                                                + "\",\"status\":\"PENDING\"}",
                                        new AtomicReference<>(),
                                        new AtomicReference<>())),
                        json);
        assertThat(foreignBody.dispatch(command()).state())
                .as("receivers that use their own acknowledgement schema are compatible")
                .isEqualTo("DISPATCHED");
    }

    @Test
    void serverErrorsStayUncertainAndExplicit4xxRejectionsAreFailed() throws Exception {
        var serverError =
                new HttpActionDispatcher(
                        properties(
                                receiver(503, "{}", new AtomicReference<>(), new AtomicReference<>())),
                        json);
        assertThat(serverError.dispatch(command()).state()).isEqualTo("UNCERTAIN");

        var gone =
                new HttpActionDispatcher(
                        properties(
                                receiver(411, "{}", new AtomicReference<>(), new AtomicReference<>())),
                        json);
        assertThat(gone.dispatch(command()).state())
                .as("411 has no special meaning; every explicit 4xx is a rejection")
                .isEqualTo("FAILED");
    }

    @Test
    void anUnreachableReceiverIsUncertainAndNeverRetried() {
        var dispatcher =
                new HttpActionDispatcher(
                        properties("http://127.0.0.1:1/actions"), json);

        assertThat(dispatcher.dispatch(command()).state()).isEqualTo("UNCERTAIN");
    }

    @Test
    void emptyOrMalformedConfigurationIsNotConfiguredAndMakesNoCall() {
        assertThat(new HttpActionDispatcher(properties(""), json).configured()).isFalse();
        assertThat(new HttpActionDispatcher(properties("http://127.0.0.1:1/actions?x=1"), json).configured())
                .as("chat/ITSM webhooks carry tokens in query parameters")
                .isTrue();
        assertThat(
                        new HttpActionDispatcher(
                                        properties("http://user:secret@127.0.0.1:1/actions"), json)
                                .configured())
                .as("userinfo credentials stay forbidden")
                .isFalse();
        assertThat(
                        new HttpActionDispatcher(
                                        new ActionDispatcherProperties(
                                                "https://itsm.example/actions",
                                                "short",
                                                java.util.List.of(),
                                                900),
                                        json)
                                .configured())
                .isFalse();
        assertThat(
                        new HttpActionDispatcher(
                                        new ActionDispatcherProperties(
                                                "https://itsm.example/actions",
                                                "",
                                                java.util.List.of(),
                                                900),
                                        json)
                                .configured())
                .as("an empty dispatch token is not configured; there is no implicit fallback")
                .isFalse();
    }

    private ActionDispatcher.Command command() {
        ObjectNode parameters = json.createObjectNode().put("service", "orders");
        return new ActionDispatcher.Command(
                requestId,
                task,
                run,
                "orders",
                "EXPAND_DB_POOL",
                parameters,
                fingerprint,
                "operator",
                "approver",
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:15:00Z"));
    }

    private ActionDispatcherProperties properties(String url) {
        return new ActionDispatcherProperties(url, "t".repeat(32), java.util.List.of(), 900);
    }

    private String receiver(
            int status,
            String response,
            AtomicReference<String> authorization,
            AtomicReference<String> requestBody)
            throws IOException {
        if (server != null) server.stop(0);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/actions",
                exchange -> {
                    authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                    requestBody.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    respond(exchange, status, response);
                });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/actions";
    }

    private static void respond(HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}

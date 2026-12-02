package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BoundedResponseBody;
import io.rcagent.common.BusinessException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Webhook adapter. A receiver must echo the request id with status APPLIED for success; any other
 * response, timeout or transport failure is UNCERTAIN and is never retried by this adapter.
 */
@Component
public final class HttpActionDispatcher implements ActionDispatcher {
    private static final int MAX_RESPONSE_BYTES = 16384;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Set<Integer> REJECTED_STATUS = Set.of(400, 401, 403, 409, 411, 413, 422);

    private final ActionDispatcherProperties properties;
    private final ObjectMapper json;
    private final Semaphore requests = new Semaphore(2);
    private final Supplier<HttpClient> clients;

    @Autowired
    public HttpActionDispatcher(ActionDispatcherProperties properties, ObjectMapper json) {
        this(
                properties,
                json,
                () ->
                        HttpClient.newBuilder()
                                .connectTimeout(Duration.ofSeconds(2))
                                .followRedirects(HttpClient.Redirect.NEVER)
                                .build());
    }

    HttpActionDispatcher(
            ActionDispatcherProperties properties,
            ObjectMapper json,
            Supplier<HttpClient> clients) {
        this.properties = properties;
        this.json = json;
        this.clients = clients;
    }

    public boolean configured() {
        try {
            URI uri = URI.create(properties.dispatchUrl());
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getQuery() == null
                    && uri.getFragment() == null
                    && uri.getPath() != null
                    && !uri.getPath().isEmpty()
                    && properties.token().length() >= 32
                    && properties.token().length() <= 1000
                    && properties.token().matches("[A-Za-z0-9._~+/-]+=*");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    @Override
    public Result dispatch(Command command) {
        if (!configured()) return Result.rejected("ACTION_DISPATCH_NOT_CONFIGURED");
        try {
            byte[] payload = json.writeValueAsBytes(payload(command));
            var response = send(payload);
            if (REJECTED_STATUS.contains(response.statusCode()))
                return Result.rejected(failureCode(response.body()));
            if (response.statusCode() != 200) return Result.uncertain("DISPATCH_HTTP_ERROR");
            JsonNode body = json.readTree(response.body());
            if (body == null
                    || !command.requestId().toString().equals(body.path("requestId").asText())
                    || !"APPLIED".equals(body.path("status").asText())) {
                return Result.uncertain("DISPATCH_RECEIPT_UNCONFIRMED");
            }
            return Result.dispatched(
                    new String(response.body(), java.nio.charset.StandardCharsets.UTF_8));
        } catch (BusinessException busy) {
            return Result.uncertain(
                    "ACTION_DISPATCH_BUSY".equals(busy.code())
                            ? "DISPATCH_BUSY"
                            : "DISPATCH_TRANSPORT_ERROR");
        } catch (Exception uncertain) {
            return Result.uncertain("DISPATCH_TRANSPORT_ERROR");
        }
    }

    private ObjectNode payload(Command command) {
        ObjectNode payload = json.createObjectNode();
        payload.put("requestId", command.requestId().toString());
        payload.put("taskId", command.taskId().toString());
        payload.put("runId", command.runId().toString());
        payload.put("service", command.service());
        payload.put("action", command.action());
        payload.set("parameters", command.parameters());
        payload.put("fingerprint", command.fingerprint());
        payload.put("requestedBy", command.requestedBy());
        payload.put("decidedBy", command.decidedBy());
        payload.put("decidedAt", command.decidedAt() == null ? null : command.decidedAt().toString());
        payload.put("deadlineAt", command.deadlineAt() == null ? null : command.deadlineAt().toString());
        return payload;
    }

    private HttpResponse<byte[]> send(byte[] payload) throws Exception {
        if (!requests.tryAcquire()) throw new BusinessException("ACTION_DISPATCH_BUSY", "下发并发已满", org.springframework.http.HttpStatus.TOO_MANY_REQUESTS);
        try (var client = clients.get()) {
            var request =
                    HttpRequest.newBuilder(URI.create(properties.dispatchUrl()))
                            .timeout(TIMEOUT)
                            .header("Authorization", "Bearer " + properties.token())
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(payload));
            var future =
                    client.sendAsync(
                            request.build(), ignored -> new BoundedResponseBody(MAX_RESPONSE_BYTES));
            try {
                return future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                client.shutdownNow();
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (java.util.concurrent.TimeoutException timeout) {
                future.cancel(true);
                client.shutdownNow();
                throw timeout;
            }
        } finally {
            requests.release();
        }
    }

    private String failureCode(byte[] body) {
        try {
            String code = json.readTree(body).path("code").asText("");
            return code.matches("[A-Z0-9_]{1,64}") ? code : "ACTION_REJECTED";
        } catch (Exception invalid) {
            return "ACTION_REJECTED";
        }
    }
}

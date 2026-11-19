package io.rcagent.remediation;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.*;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

@Component
@EnableConfigurationProperties(RemediationProperties.class)
public final class HttpMockControl implements MockControl {
    private final RemediationProperties properties;
    private final ObjectMapper json;
    private final Semaphore requests = new Semaphore(2);
    private final Supplier<HttpClient> clients;

    @Autowired
    public HttpMockControl(RemediationProperties properties, ObjectMapper json) {
        this(
                properties,
                json,
                () ->
                        HttpClient.newBuilder()
                                .connectTimeout(Duration.ofSeconds(2))
                                .followRedirects(HttpClient.Redirect.NEVER)
                                .build());
    }

    HttpMockControl(
            RemediationProperties properties, ObjectMapper json, Supplier<HttpClient> clients) {
        this.properties = properties;
        this.json = json;
        this.clients = clients;
    }

    public boolean configured() {
        try {
            URI uri = URI.create(properties.mockUrl());
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getQuery() == null
                    && uri.getFragment() == null
                    && "/".equals(uri.getPath())
                    && properties.controlToken().length() >= 32
                    && properties.controlToken().length() <= 1000
                    && properties.controlToken().matches("[A-Za-z0-9._~+/-]+=*");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public State snapshot() {
        if (!configured()) throw failure("MOCK_CONTROL_DISABLED");
        try {
            var response = send("api/mock/state", null);
            if (response.statusCode() != 200) throw failure("MOCK_CONTROL_UNAVAILABLE");
            var state = json.readValue(response.body(), State.class);
            if (state == null) throw failure("MOCK_CONTROL_UNAVAILABLE");
            return state;
        } catch (Exception e) {
            throw failure("MOCK_CONTROL_UNAVAILABLE");
        }
    }

    public Result restore(UUID requestId, UUID epoch, long revision) {
        return dispatch(
                "api/mock/phase",
                Map.of(
                        "requestId",
                        requestId,
                        "expectedEpoch",
                        epoch,
                        "expectedRevision",
                        revision,
                        "phase",
                        "NORMAL"),
                requestId,
                epoch,
                revision,
                "RESTORE_MOCK_OUTPUT");
    }

    @Override
    public Result execute(UUID requestId, UUID epoch, long revision, String action) {
        if (action == null || "RESTORE_MOCK_OUTPUT".equals(action)) {
            return restore(requestId, epoch, revision);
        }
        if (!ALLOWED_ACTIONS.contains(action)) return new Result("REJECTED", null);
        return dispatch(
                "api/mock/remediate",
                Map.of(
                        "requestId",
                        requestId,
                        "expectedEpoch",
                        epoch,
                        "expectedRevision",
                        revision,
                        "action",
                        action),
                requestId,
                epoch,
                revision,
                action);
    }

    private Result dispatch(
            String path,
            Map<String, Object> payload,
            UUID requestId,
            UUID epoch,
            long revision,
            String action) {
        if (!configured()) return new Result("REJECTED", null);
        try {
            byte[] body = json.writeValueAsBytes(payload);
            var response = send(path, body);
            if (Set.of(400, 401, 403, 409, 411, 413).contains(response.statusCode()))
                return new Result("REJECTED", null);
            if (response.statusCode() != 200) return new Result("UNCERTAIN", null);
            var receipt = json.readValue(response.body(), Receipt.class);
            if (!receipt.matches(requestId, epoch, revision, action)) return new Result("UNCERTAIN", null);
            return new Result("APPLIED", receipt);
        } catch (BusinessException failure) {
            return new Result(
                    "MOCK_CONTROL_BUSY".equals(failure.code()) ? "REJECTED" : "UNCERTAIN", null);
        } catch (Exception failure) {
            return new Result("UNCERTAIN", null);
        }
    }

    private HttpResponse<byte[]> send(String path, byte[] body) throws Exception {
        if (!requests.tryAcquire()) throw failure("MOCK_CONTROL_BUSY");
        try (var client = clients.get()) {
            var request =
                    HttpRequest.newBuilder(URI.create(properties.mockUrl()).resolve(path))
                            .timeout(Duration.ofSeconds(5))
                            .header("Authorization", "Bearer " + properties.controlToken());
            if (body == null) request.GET();
            else
                request.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body));
            var future =
                    client.sendAsync(request.build(), ignored -> new BoundedResponseBody(16384));
            try {
                return future.get(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                client.shutdownNow();
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (TimeoutException timeout) {
                future.cancel(true);
                client.shutdownNow();
                throw timeout;
            }
        } finally {
            requests.release();
        }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "模拟控制不可用；不代表真实环境故障或恢复", HttpStatus.BAD_GATEWAY);
    }
}

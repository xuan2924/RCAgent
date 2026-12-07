package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BusinessException;
import io.rcagent.common.WebhookClient;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * Webhook adapter for enterprise action receivers (ITSM, Ansible AWX, ArgoCD). A standard HTTP 2xx
 * means the receiver accepted the command; an explicit 4xx rejection is FAILED; 5xx, redirects,
 * timeouts and transport failures are UNCERTAIN and are never retried by this adapter. Receivers do
 * not have to echo the request id or a proprietary status field.
 */
@Component
public final class HttpActionDispatcher implements ActionDispatcher {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final ActionDispatcherProperties properties;
    private final ObjectMapper json;
    private final WebhookClient webhooks =
            new WebhookClient(2, "ACTION_DISPATCH_BUSY", "下发并发已满");

    public HttpActionDispatcher(ActionDispatcherProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    public boolean configured() {
        return WebhookClient.configured(properties.dispatchUrl(), properties.token());
    }

    @Override
    public Result dispatch(Command command) {
        if (!configured()) return Result.rejected("ACTION_DISPATCH_NOT_CONFIGURED");
        try {
            byte[] payload = json.writeValueAsBytes(payload(command));
            var response =
                    webhooks.post(
                            properties.dispatchUrl(),
                            properties.token(),
                            TIMEOUT,
                            payload,
                            Map.of());
            int status = response.statusCode();
            if (status >= 400 && status < 500) return Result.rejected(failureCode(response.body()));
            if (status < 200 || status >= 300) return Result.uncertain("DISPATCH_HTTP_ERROR");
            return Result.dispatched(receipt(status, response.body()));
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

    /** A 202/204 async acknowledgement may have no body; keep an honest receipt for the ledger. */
    private static String receipt(int status, byte[] body) {
        if (body != null && body.length > 0) {
            return new String(body, java.nio.charset.StandardCharsets.UTF_8);
        }
        return "{\"status\":\"ACCEPTED\",\"httpStatus\":" + status + "}";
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

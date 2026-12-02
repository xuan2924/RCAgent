package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BusinessException;
import io.rcagent.common.WebhookClient;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

/**
 * Webhook adapter. A receiver must echo the request id with status APPLIED for success; any other
 * response, timeout or transport failure is UNCERTAIN and is never retried by this adapter.
 */
@Component
public final class HttpActionDispatcher implements ActionDispatcher {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Set<Integer> REJECTED_STATUS = Set.of(400, 401, 403, 409, 411, 413, 422);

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
            if (REJECTED_STATUS.contains(response.statusCode()))
                return Result.rejected(failureCode(response.body()));
            if (response.statusCode() != 200) return Result.uncertain("DISPATCH_HTTP_ERROR");
            JsonNode body = json.readTree(response.body());
            if (body == null
                    || !command.requestId().toString().equals(body.path("requestId").asText())
                    || !"APPLIED".equals(body.path("status").asText())) {
                return Result.uncertain("DISPATCH_RECEIPT_UNCONFIRMED");
            }
            return Result.dispatched(response.bodyText());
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

    private String failureCode(byte[] body) {
        try {
            String code = json.readTree(body).path("code").asText("");
            return code.matches("[A-Z0-9_]{1,64}") ? code : "ACTION_REJECTED";
        } catch (Exception invalid) {
            return "ACTION_REJECTED";
        }
    }
}

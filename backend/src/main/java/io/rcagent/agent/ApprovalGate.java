package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;

import io.rcagent.common.*;

import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** No database transaction spans the wait or the authorized tool execution. */
public final class ApprovalGate implements ToolAuthorization {
    @FunctionalInterface
    interface Pause {
        void await() throws InterruptedException;
    }

    private final ToolPolicy policy;
    private final ApprovalStore store;
    private final ObjectMapper canonical;
    private final Pause pause;
    private io.rcagent.workspace.WorkspaceService workspace;

    public ApprovalGate(
            ToolPolicy policy,
            ApprovalStore store,
            ObjectMapper json,
            io.rcagent.workspace.WorkspaceService workspace) {
        this(policy, store, json);
        this.workspace = Objects.requireNonNull(workspace);
    }

    public ApprovalGate(ToolPolicy policy, ApprovalStore store, ObjectMapper json) {
        this(policy, store, json, () -> Thread.sleep(500));
    }

    ApprovalGate(ToolPolicy policy, ApprovalStore store, ObjectMapper json, Pause pause) {
        this.policy = policy;
        this.store = store;
        this.pause = pause;
        this.canonical = json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    public void authorize(io.rcagent.task.TaskView task, UUID run, DiagnosticModel.Call call, Runnable active) {
        var handler=ToolDefinitions.require(call.name()).handler();
        boolean scan=handler==ToolDefinitions.Handler.LOGS || handler==ToolDefinitions.Handler.OBSERVATIONS;
        authorize(task.id(),run,call,active,scan && java.time.Duration.between(task.start(),task.end()).compareTo(java.time.Duration.ofHours(1))>0);
    }
    public void authorize(UUID task, UUID run, DiagnosticModel.Call call, Runnable active) {
        authorize(task,run,call,active,false);
    }
    private void authorize(UUID task, UUID run, DiagnosticModel.Call call, Runnable active, boolean broadWindow) {
        active.run();
        var decision = policy.decision(call.name());
        if (decision == ToolPolicy.Decision.DENY) throw failure("AGENT_TOOL_DENIED");
        if (decision == ToolPolicy.Decision.AUTO && !broadWindow) {
            try {
                if (!risky(call)) return;
            } catch (BusinessException e) {
                if (!"AGENT_TOOL_INVALID".equals(e.code())) throw e;
                throw new InvalidAutoParameters();
            }
        }
        if ("workspace".equals(call.name())
                && workspace != null
                && !workspace.parse(call.arguments()).requiresApproval()) return;
        String parameters = canonicalParameters(call.arguments());
        String fingerprint = fingerprint(task, run, call.name(), parameters);
        UUID approval =
                store.request(
                        task,
                        run,
                        call.name(),
                        fingerprint,
                        displayParameters(parameters),
                        policy.approvalSeconds());
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw failure("AGENT_INTERRUPTED");
            // consume checks the persisted parent lease and expiry on every iteration.
            var state = store.consume(task, run, approval, fingerprint);
            if (state == ApprovalStore.State.CONSUMED) {
                active.run();
                return;
            }
            if (state != ApprovalStore.State.PENDING && state != ApprovalStore.State.APPROVED)
                throw failure("APPROVAL_" + state);
            try {
                pause.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw failure("AGENT_INTERRUPTED");
            }
        }
    }

    static final class InvalidAutoParameters extends BusinessException {
        InvalidAutoParameters() { super("AGENT_TOOL_INVALID", "工具参数无效", HttpStatus.BAD_REQUEST); }
    }

    private boolean risky(DiagnosticModel.Call call) {
        try {
            var args = canonical.readTree(canonicalParameters(call.arguments()));
            return ("aggregate_log_patterns".equals(call.name())
                            && !Set.of("WARN", "ERROR", "FATAL")
                                    .contains(args.path("severity").asText("")))
                    || ("query_logs".equals(call.name()) && args.path("offset").asInt() > 1000)
                    || ("workspace".equals(call.name())
                            && Set.of("WRITE", "SHELL").contains(args.path("kind").asText()));
        } catch (JsonProcessingException e) { throw failure("AGENT_TOOL_INVALID"); }
    }

    String canonicalParameters(String arguments) {
        try {
            Object parsed = canonical.readValue(arguments, Object.class);
            if (!(parsed instanceof Map<?, ?>)) throw failure("AGENT_TOOL_INVALID");
            return canonical.writeValueAsString(parsed);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw failure("AGENT_TOOL_INVALID");
        }
    }

    private String displayParameters(String parameters) {
        try {
            return canonical.writeValueAsString(redact(canonical.readTree(parameters)));
        } catch (JsonProcessingException e) {
            throw failure("AGENT_TOOL_INVALID");
        }
    }

    private JsonNode redact(JsonNode value) {
        if (value.isObject()) {
            var result = canonical.createObjectNode();
            value.fields()
                    .forEachRemaining(
                            field ->
                                    result.set(
                                            ObservationRedaction.redact(field.getKey()),
                                            ObservationRedaction.isCredentialField(field.getKey())
                                                    ? canonical
                                                            .getNodeFactory()
                                                            .textNode("[REDACTED]")
                                                    : redact(field.getValue())));
            return result;
        }
        if (value.isArray()) {
            var result = canonical.createArrayNode();
            value.forEach(item -> result.add(redact(item)));
            return result;
        }
        return value.isTextual()
                ? canonical
                        .getNodeFactory()
                        .textNode(ObservationRedaction.redact(value.textValue()))
                : value;
    }

    static String fingerprint(UUID task, UUID run, String tool, String parameters) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(
                                            (task + "\n" + run + "\n" + tool + "\n" + parameters)
                                                    .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Required SHA-256 unavailable", e);
        }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "工具操作未获当前运行的有效授权", HttpStatus.CONFLICT);
    }
}

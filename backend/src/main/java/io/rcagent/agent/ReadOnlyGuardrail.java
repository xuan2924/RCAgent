package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Stateless read-only fence. It only rejects policy-denied and unbounded observation work; it
 * never persists, waits, or authorizes side effects. Rejections return to the model as a structured
 * {@code executed:false} result so it can rewrite the query within the task window.
 */
public final class ReadOnlyGuardrail implements ToolAuthorization {
    static final String DENIED = "TOOL_GUARDRAIL_DENIED";
    private static final Set<String> SEVERITIES = Set.of("WARN", "ERROR", "FATAL");
    private static final int MAX_OFFSET = 1000;

    private final ToolPolicy policy;
    private final ObjectMapper json;

    public ReadOnlyGuardrail(ToolPolicy policy, ObjectMapper json) {
        this.policy = Objects.requireNonNull(policy);
        this.json = Objects.requireNonNull(json);
    }

    @Override
    public void authorize(TaskView task, UUID run, DiagnosticModel.Call call, Runnable active) {
        active.run();
        if (policy.decision(call.name()) == ToolPolicy.Decision.DENY)
            throw new BusinessException("AGENT_TOOL_DENIED", "工具策略拒绝执行", HttpStatus.FORBIDDEN);
        JsonNode args;
        try {
            args = json.readTree(call.arguments());
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        if (args == null || !args.isObject()) throw invalid();
        if ("query_logs".equals(call.name()) && args.path("offset").asInt() > MAX_OFFSET)
            throw denied();
        if ("aggregate_log_patterns".equals(call.name())
                && !SEVERITIES.contains(args.path("severity").asText("").toUpperCase(Locale.ROOT)))
            throw denied();
        if (ToolDefinitions.require(call.name()).evidenceKind()
                        == ToolDefinitions.EvidenceKind.OBSERVATION
                && ObservationWindow.resolve(task, args).broad()) throw denied();
    }

    private static BusinessException denied() {
        return new BusinessException(
                DENIED, "只读护栏拒绝执行该参数组合", HttpStatus.UNPROCESSABLE_ENTITY);
    }

    private static BusinessException invalid() {
        return new BusinessException("AGENT_TOOL_INVALID", "工具参数无效", HttpStatus.BAD_REQUEST);
    }
}

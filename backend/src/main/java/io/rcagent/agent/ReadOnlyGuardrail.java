package io.rcagent.agent;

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
 *
 * <p>Argument shape and bounds come from the Jakarta-validated records, not ad-hoc JSON parsing.
 */
public final class ReadOnlyGuardrail implements ToolAuthorization {
    static final String DENIED = "TOOL_GUARDRAIL_DENIED";
    private static final Set<String> SEVERITIES = Set.of("WARN", "ERROR", "FATAL");
    private static final int MAX_OFFSET = 1000;

    private final ToolPolicy policy;

    public ReadOnlyGuardrail(ToolPolicy policy, ObjectMapper json) {
        this.policy = Objects.requireNonNull(policy);
        // The mapper is retained for constructor compatibility; structural validation is typed.
        Objects.requireNonNull(json);
    }

    @Override
    public void authorize(TaskView task, UUID run, DiagnosticModel.Call call, Runnable active) {
        active.run();
        ToolDefinitions.Definition definition = ToolDefinitions.require(call.name());
        if (definition.handler() != ToolDefinitions.Handler.REPORT
                && policy.decision(call.name()) == ToolPolicy.Decision.DENY)
            throw new BusinessException("AGENT_TOOL_DENIED", "工具策略拒绝执行", HttpStatus.FORBIDDEN);
        if (definition.handler() == ToolDefinitions.Handler.REPORT) return;
        var arguments = ToolArguments.bindGuardrail(call.arguments());
        if ("query_logs".equals(call.name())
                && arguments.offset() != null
                && arguments.offset() > MAX_OFFSET) throw denied();
        if ("aggregate_log_patterns".equals(call.name())) {
            String severity =
                    arguments.severity() == null
                            ? ""
                            : arguments.severity().toUpperCase(Locale.ROOT);
            if (!SEVERITIES.contains(severity)) throw denied();
        }
        if (definition.evidenceKind() == ToolDefinitions.EvidenceKind.OBSERVATION
                && ObservationWindow.resolve(task, arguments.start(), arguments.end()).broad())
            throw denied();
    }

    private static BusinessException denied() {
        return new BusinessException(
                DENIED, "只读护栏拒绝执行该参数组合", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}

package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.springframework.http.HttpStatus;

import java.util.Objects;

/** Fixed internal dispatch only; authorization and budgets remain owned by DiagnosticRuntime. */
public final class DiagnosticToolDispatcher implements DiagnosticTools {
    private final DiagnosticTools logs, observations, knowledge, attachments, delegation;

    public DiagnosticToolDispatcher(
            DiagnosticTools logs,
            DiagnosticTools observations,
            DiagnosticTools knowledge,
            DiagnosticTools attachments,
            DiagnosticTools delegation) {
        this.logs = Objects.requireNonNull(logs);
        this.observations = Objects.requireNonNull(observations);
        this.knowledge = Objects.requireNonNull(knowledge);
        this.attachments = Objects.requireNonNull(attachments);
        this.delegation = Objects.requireNonNull(delegation);
    }

    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable active) {
        DiagnosticTools adapter =
                switch (ToolDefinitions.require(call.name()).handler()) {
                    case LOGS -> logs;
                    case OBSERVATIONS -> observations;
                    case KNOWLEDGE -> knowledge;
                    case ATTACHMENTS -> attachments;
                    case DELEGATION -> delegation;
                    case READ_EVIDENCE ->
                            throw new BusinessException(
                                    "AGENT_TOOL_DENIED", "证据读取仅由当前运行处理", HttpStatus.FORBIDDEN);
                };
        return adapter.execute(task, call, active);
    }
}

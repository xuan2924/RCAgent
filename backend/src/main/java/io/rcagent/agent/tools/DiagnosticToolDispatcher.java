package io.rcagent.agent.tools;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.springframework.http.HttpStatus;

import java.util.Objects;

/** Fixed internal dispatch only; authorization and budgets remain owned by DiagnosticRuntime. */
public final class DiagnosticToolDispatcher implements DiagnosticTools {
    private final DiagnosticTools logs, observations, changes, knowledge, attachments;

    public DiagnosticToolDispatcher(
            DiagnosticTools logs,
            DiagnosticTools observations,
            DiagnosticTools knowledge,
            DiagnosticTools attachments) {
        this(
                logs,
                observations,
                (task, call, active) -> {
                    throw new BusinessException(
                            "AGENT_TOOL_DENIED", "变更事件查询未装配", HttpStatus.FORBIDDEN);
                },
                knowledge,
                attachments);
    }

    public DiagnosticToolDispatcher(
            DiagnosticTools logs,
            DiagnosticTools observations,
            DiagnosticTools changes,
            DiagnosticTools knowledge,
            DiagnosticTools attachments) {
        this.logs = Objects.requireNonNull(logs);
        this.observations = Objects.requireNonNull(observations);
        this.changes = Objects.requireNonNull(changes);
        this.knowledge = Objects.requireNonNull(knowledge);
        this.attachments = Objects.requireNonNull(attachments);
    }

    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable active) {
        DiagnosticTools adapter =
                switch (ToolDefinitions.require(call.name()).handler()) {
                    case LOGS -> logs;
                    case OBSERVATIONS -> observations;
                    case CHANGES -> changes;
                    case KNOWLEDGE -> knowledge;
                    case ATTACHMENTS -> attachments;
                    case READ_EVIDENCE ->
                            throw new BusinessException(
                                    "AGENT_TOOL_DENIED", "证据读取仅由当前运行处理", HttpStatus.FORBIDDEN);
                    case REPORT ->
                            throw new BusinessException(
                                    "AGENT_TOOL_DENIED", "报告提交仅由当前运行处理", HttpStatus.FORBIDDEN);
                };
        return adapter.execute(task, call, active);
    }
}

package io.rcagent.agent.tools;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.task.TaskView;

import java.util.UUID;

/** Called after policy checks and before every tool, including runtime-local tools. */
@FunctionalInterface
public interface ToolAuthorization {
    void authorize(TaskView task, UUID run, DiagnosticModel.Call call, Runnable active);
}

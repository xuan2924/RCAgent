package io.rcagent.agent;

import java.util.UUID;

/** Called after role permission validation and before every tool, including runtime-local tools. */
@FunctionalInterface
public interface ToolAuthorization {
    void authorize(UUID task, UUID run, DiagnosticModel.Call call, Runnable active);
    default void authorize(io.rcagent.task.TaskView task, UUID run, DiagnosticModel.Call call, Runnable active) {
        authorize(task.id(),run,call,active);
    }
}

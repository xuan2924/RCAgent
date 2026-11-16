package io.rcagent.agent;

import java.util.UUID;

/** Called after role permission validation and before every tool, including runtime-local tools. */
@FunctionalInterface
public interface ToolAuthorization {
    void authorize(UUID task, UUID run, DiagnosticModel.Call call, Runnable active);
    static ToolAuthorization unrestrictedForTests() { return (task, run, call, active) -> active.run(); }
}

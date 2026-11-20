package io.rcagent.agent;

import io.rcagent.task.TaskView;

import java.util.UUID;

/** Every mutation must fence against the persisted task lease in a short transaction. */
public interface AgentJournal {
    default java.util.List<io.rcagent.alert.AlertMapper.Context> alertContext(UUID task) { return java.util.List.of(); }

    default void modelStart(UUID id,UUID task,UUID run,String role,UUID child,int round,String mode) {}
    default void modelFinish(UUID id,String state,DiagnosticModel.Usage usage,long ms) {}
    default void event(UUID task,UUID run,String type,String summary,UUID invocation) { event(task,run,type,summary); }
    TaskView checkActive(UUID taskId, UUID runId);

    void event(UUID taskId, UUID runId, String type, String summary);

    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result);

    /** Only the runtime's completed read-only query allowlist may request a checkpoint. */
    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result, boolean checkpoint);

    default UUID evidence(UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint, UUID invocation) {
        return evidence(task, run, result, checkpoint);
    }

    /**
     * Adopt prior query results into this lease; never restores conversation, permissions or
     * pending calls.
     */
    java.util.Map<UUID, DiagnosticTools.Result> resume(UUID taskId, UUID runId);

    void report(UUID taskId, UUID runId, DiagnosticReport report);
}

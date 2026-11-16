package io.rcagent.agent;

import io.rcagent.task.TaskView;
import java.util.UUID;

/** Every mutation must fence against the persisted task lease in a short transaction. */
public interface AgentJournal {
    TaskView checkActive(UUID taskId, UUID runId);
    void event(UUID taskId, UUID runId, String type, String summary);
    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result);
    /** Only the runtime's completed read-only query allowlist may request a checkpoint. */
    default UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result, boolean checkpoint) {
        return evidence(taskId, runId, result);
    }
    /** Adopt prior query results into this lease; never restores conversation, permissions or pending calls. */
    default java.util.Map<UUID, DiagnosticTools.Result> resume(UUID taskId, UUID runId) { return java.util.Map.of(); }
    void report(UUID taskId, UUID runId, DiagnosticReport report);
}

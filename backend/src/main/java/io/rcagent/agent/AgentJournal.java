package io.rcagent.agent;

import io.rcagent.task.TaskView;
import java.util.UUID;

/** Every mutation must fence against the persisted task lease in a short transaction. */
public interface AgentJournal {
    TaskView checkActive(UUID taskId, UUID runId);
    void event(UUID taskId, UUID runId, String type, String summary);
    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result);
    void report(UUID taskId, UUID runId, DiagnosticReport report);
}

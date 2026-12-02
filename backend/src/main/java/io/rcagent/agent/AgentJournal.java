package io.rcagent.agent;

import io.rcagent.task.TaskView;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Every mutation must fence against the persisted task lease in a short transaction. */
public interface AgentJournal {
    /** Alert context captured at intake; untrusted input, never an instruction or current state. */
    record AlertContext(
            String eventId,
            String alertId,
            String source,
            String startsAt,
            String receivedAt,
            String name,
            String statusAtIntake,
            String summary,
            long upstreamTruncated) {}

    List<AlertContext> alertContext(UUID task);

    void modelStart(UUID id, UUID task, UUID run, String role, UUID child, int round, String mode);

    void modelFinish(UUID id, String state, DiagnosticModel.Usage usage, long ms);

    TaskView checkActive(UUID taskId, UUID runId);

    void event(UUID taskId, UUID runId, String type, String summary);

    void event(UUID taskId, UUID runId, String type, String summary, UUID invocation);

    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result);

    /** Only the runtime's completed read-only query allowlist may request a checkpoint. */
    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result, boolean checkpoint);

    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result, boolean checkpoint, UUID invocation);

    /**
     * Adopt prior query results into this lease; never restores conversation, permissions or
     * pending calls.
     */
    Map<UUID, DiagnosticTools.Result> resume(UUID taskId, UUID runId);

    void report(UUID taskId, UUID runId, DiagnosticReport report);
}

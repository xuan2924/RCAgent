package io.rcagent.agent;

import io.rcagent.task.TaskView;

import java.util.List;
import java.util.UUID;

/** Every mutation fences against the persisted task lease in its own single statement. */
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

    /** Records the model that actually answered; implementations without failover may ignore it. */
    default void modelFinish(
            UUID id, String state, DiagnosticModel.Usage usage, long ms, String model) {
        modelFinish(id, state, usage, ms);
    }

    TaskView checkActive(UUID taskId, UUID runId);

    void event(UUID taskId, UUID runId, String type, String summary);

    void event(UUID taskId, UUID runId, String type, String summary, UUID invocation);

    /** Saves evidence tied to the tool invocation that produced it. */
    UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result, UUID invocation);

    default UUID evidence(UUID taskId, UUID runId, DiagnosticTools.Result result) {
        return evidence(taskId, runId, result, null);
    }

    void report(UUID taskId, UUID runId, DiagnosticReport report);
}

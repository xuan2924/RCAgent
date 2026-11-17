package io.rcagent.agent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ChildExecutions {
    record View(
            UUID id,
            UUID runId,
            DiagnosticRole role,
            String goal,
            String status,
            DiagnosticReport report,
            String failure,
            Instant createdAt,
            Instant completedAt) {}

    UUID begin(UUID task, UUID run, DiagnosticRole role, String goal);

    void finish(UUID task, UUID run, UUID child, DiagnosticReport report, String failure);

    List<View> list(UUID task);
}

package io.rcagent.task;

import java.util.UUID;

/** Implementations must check the persisted lease before every tool and bounded external call. */
@FunctionalInterface
public interface DiagnosticExecutor {
    void execute(UUID taskId, UUID leaseToken);
}

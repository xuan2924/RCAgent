package io.rcagent.task;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TaskExecution {
    private static final Logger LOG = LoggerFactory.getLogger(TaskExecution.class);
    private final ExecutionStore store;
    private final DiagnosticExecutor executor;
    public TaskExecution(ExecutionStore store, DiagnosticExecutor executor) { this.store=store; this.executor=executor; }
    public void execute(UUID id) {
        var claimed = store.claim(id);
        if (claimed.isEmpty()) return;
        UUID token = claimed.get();
        try {
            executor.execute(id, token);
            store.finish(id, token, "COMPLETED", null);
        } catch (Exception e) {
            LOG.warn("Task {} execution failed ({})", id, e.getClass().getSimpleName());
            store.finish(id, token, "FAILED", "EXECUTION_FAILED");
        }
    }
}

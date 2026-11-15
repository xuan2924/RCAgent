package io.rcagent.task;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import io.rcagent.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class TaskExecution {
    private static final Logger LOG = LoggerFactory.getLogger(TaskExecution.class);
    private final Map<UUID, Thread> active = new ConcurrentHashMap<>();
    private final ExecutionStore store;
    private final DiagnosticExecutor executor;
    public TaskExecution(ExecutionStore store, DiagnosticExecutor executor) { this.store=store; this.executor=executor; }
    public void execute(UUID id) {
        var claimed = store.claim(id);
        if (claimed.isEmpty()) return;
        UUID token = claimed.get();
        active.put(token, Thread.currentThread());
        try {
            executor.execute(id, token);
            store.finish(id, token, "COMPLETED", null);
        } catch (Exception e) {
            LOG.warn("Task {} execution failed ({})", id, e.getClass().getSimpleName());
            store.finish(id, token, "FAILED", e instanceof BusinessException business ? business.code() : "EXECUTION_FAILED");
        } finally {
            active.remove(token);
        }
    }
    public Set<UUID> activeTokens() { return Set.copyOf(active.keySet()); }
    public void interruptLostLeases(Set<UUID> checked, Set<UUID> renewed) {
        for (UUID token : checked) {
            if (!renewed.contains(token)) {
                Thread thread = active.get(token);
                if (thread != null) thread.interrupt();
            }
        }
    }
}

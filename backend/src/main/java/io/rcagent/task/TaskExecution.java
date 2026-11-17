package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TaskExecution {
    private static final Logger LOG = LoggerFactory.getLogger(TaskExecution.class);
    private final Map<UUID, ActiveExecution> active = new ConcurrentHashMap<>();
    private final ExecutionStore store;
    private final DiagnosticExecutor executor;

    public TaskExecution(ExecutionStore store, DiagnosticExecutor executor) {
        this.store = store;
        this.executor = executor;
    }

    public void execute(UUID id) {
        var claimed = store.claim(id);
        if (claimed.isEmpty()) return;
        var run = new RunIdentity(id, claimed.get());
        UUID token = run.runId();
        var handle = new ActiveExecution(Thread.currentThread());
        active.put(token, handle);
        try {
            String failure = null;
            try {
                executor.execute(run.taskId(), run.runId());
            } catch (Exception e) {
                LOG.warn("Task {} execution failed ({})", id, e.getClass().getSimpleName());
                failure =
                        e instanceof BusinessException business
                                ? business.code()
                                : "EXECUTION_FAILED";
            }
            // Persistence failures must escape to Kafka, not be reclassified as diagnosis failures.
            store.finish(
                    id,
                    token,
                    failure == null ? TaskStatus.COMPLETED.name() : TaskStatus.FAILED.name(),
                    failure);
        } finally {
            handle.close();
            active.remove(token);
        }
    }

    /** Serializes lease interruption with completion before a pool thread can be reused. */
    private static final class ActiveExecution {
        private final Thread thread;
        private boolean closed;

        ActiveExecution(Thread thread) {
            this.thread = thread;
        }

        synchronized void interrupt() {
            if (!closed) thread.interrupt();
        }

        synchronized void close() {
            closed = true;
        }
    }

    public Set<UUID> activeTokens() {
        return Set.copyOf(active.keySet());
    }

    public void interruptLostLeases(Set<UUID> checked, Set<UUID> renewed) {
        for (UUID token : checked) {
            if (!renewed.contains(token)) {
                ActiveExecution handle = active.get(token);
                if (handle != null) handle.interrupt();
            }
        }
    }
}

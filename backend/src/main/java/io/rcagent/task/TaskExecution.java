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
    private final Map<UUID, ActiveExecution> activeByTask = new ConcurrentHashMap<>();
    private final ExecutionStore store;
    private final DiagnosticExecutor executor;

    public TaskExecution(ExecutionStore store, DiagnosticExecutor executor) {
        this.store = store;
        this.executor = executor;
    }

    public void executeClaimed(UUID taskId, UUID runId) {
        var handle = new ActiveExecution(Thread.currentThread());
        active.put(runId, handle);
        activeByTask.put(taskId, handle);
        try {
            String failure = null;
            try {
                executor.execute(taskId, runId);
            } catch (Exception e) {
                LOG.warn("Task {} execution failed ({})", taskId, e.getClass().getSimpleName());
                failure =
                        e instanceof BusinessException business
                                ? business.code()
                                : "EXECUTION_FAILED";
            }
            // Persistence failures leave the lease recoverable; they are not diagnosis failures.
            if (failure == null) {
                if (!store.finish(taskId, runId, TaskStatus.COMPLETED.name(), null)) {
                    // I2: completion requires a report for this run. Without one the task must not
                    // silently become COMPLETED; a live lease still lets us record the honest failure.
                    store.finish(taskId, runId, TaskStatus.FAILED.name(), "REPORT_MISSING");
                }
            } else {
                store.finish(taskId, runId, TaskStatus.FAILED.name(), failure);
            }
        } finally {
            handle.close();
            active.remove(runId);
            activeByTask.remove(taskId, handle);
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

    public Set<UUID> activeRunIds() {
        return Set.copyOf(active.keySet());
    }

    public void interruptLostLeases(Set<UUID> checkedRunIds, Set<UUID> renewedRunIds) {
        for (UUID runId : checkedRunIds) {
            if (!renewedRunIds.contains(runId)) {
                ActiveExecution handle = active.get(runId);
                if (handle != null) handle.interrupt();
            }
        }
    }

    /** Cancel notification path: interrupt the local executor instead of waiting for the next DB poll. */
    public void interruptTask(UUID taskId) {
        ActiveExecution handle = activeByTask.get(taskId);
        if (handle != null) handle.interrupt();
    }
}

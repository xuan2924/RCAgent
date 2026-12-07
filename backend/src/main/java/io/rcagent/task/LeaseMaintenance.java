package io.rcagent.task;

import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class LeaseMaintenance {
    private final TaskExecution execution;
    private final TaskMapper mapper;
    private final MyBatisExecutionStore store;

    public LeaseMaintenance(
            TaskExecution execution,
            TaskMapper mapper,
            MyBatisExecutionStore store) {
        this.execution = execution;
        this.mapper = mapper;
        this.store = store;
    }

    /** Driven by TaskWorker's dedicated heartbeat thread, never by the shared scheduler. */
    public void maintain() {
        var runIds = execution.activeRunIds();
        if (!runIds.isEmpty()) {
            var renewed =
                    new HashSet<>(
                            mapper.renewActive(runIds));
            execution.interruptLostLeases(runIds, renewed);
        }
        store.recover();
    }
}

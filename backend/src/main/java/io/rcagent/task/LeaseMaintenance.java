package io.rcagent.task;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class LeaseMaintenance {
    private final TaskExecution execution;
    private final TaskMapper mapper;
    private final MyBatisExecutionStore store;
    private final SchedulingProperties config;

    public LeaseMaintenance(
            TaskExecution execution,
            TaskMapper mapper,
            MyBatisExecutionStore store,
            SchedulingProperties config) {
        this.execution = execution;
        this.mapper = mapper;
        this.store = store;
        this.config = config;
    }

    @Scheduled(fixedDelay = 10000)
    public void maintain() {
        var tokens = execution.activeTokens();
        if (!tokens.isEmpty()) {
            var renewed =
                    new HashSet<>(
                            mapper.renewActive(
                                    tokens, config.leaseSeconds(), config.timeoutSeconds()));
            execution.interruptLostLeases(tokens, renewed);
        }
        store.recover();
    }
}

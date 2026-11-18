package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Repository
public class MyBatisExecutionStore implements ExecutionStore {
    private final TaskMapper mapper;
    private final SchedulingProperties config;

    public MyBatisExecutionStore(TaskMapper mapper, SchedulingProperties config) {
        this.mapper = mapper;
        this.config = config;
    }

    public Optional<UUID> claim(UUID id) {
        UUID token = UUID.randomUUID();
        return mapper.claim(id, token, config.leaseSeconds(), config.maxAttempts()) == 1
                ? Optional.of(token)
                : Optional.empty();
    }

    public boolean heartbeat(UUID id, UUID token) {
        return mapper.heartbeat(id, token, config.leaseSeconds(), config.timeoutSeconds()) == 1;
    }

    @Transactional
    public boolean finish(UUID id, UUID token, String status, String failure) {
        if (!TaskStatus.fromWire(status).isExecutionOutcome())
            throw new IllegalArgumentException("Invalid terminal status");
        // Lock first; the following UPDATE evaluates wall-clock expiry after any lock wait.
        if (mapper.lockExecution(id, token).isEmpty()) return false;
        return mapper.finish(id, token, status, failure, config.timeoutSeconds()) == 1;
    }

    public void cancel(UUID id) {
        if (mapper.cancel(id) == 0) {
            String state =
                    mapper.status(id)
                            .orElseThrow(
                                    () ->
                                            new BusinessException(
                                                    "TASK_NOT_FOUND",
                                                    "诊断任务不存在",
                                                    HttpStatus.NOT_FOUND));
            if (!state.equals("CANCELLED") && !state.equals("NEEDS_ATTENTION"))
                throw new BusinessException("TASK_TERMINAL", "任务已结束，不能取消", HttpStatus.CONFLICT);
        }
    }

    @Transactional
    public int recover() {
        return mapper.recover(config.maxAttempts(), config.timeoutSeconds());
    }
}

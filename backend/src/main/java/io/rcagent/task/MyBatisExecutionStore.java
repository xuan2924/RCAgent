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

    @Transactional
    public Optional<RunIdentity> claimNext() {
        mapper.expireQueued();
        if (mapper.activeRuns()>=config.maxActiveRuns()) return Optional.empty();
        UUID token=UUID.randomUUID();
        return mapper.claimNext(token,config.leaseSeconds(),config.maxAttempts()).map(id -> new RunIdentity(id,token));
    }

    /** Claims up to {@code limit} queued tasks with SKIP LOCKED; concurrent workers never receive the same row. */
    @Transactional
    public List<RunIdentity> claimBatch(int limit) {
        if (limit < 1) return List.of();
        // Advisory lock first; the count below is a new statement, so it sees rows the previous holder committed.
        mapper.lockClaim();
        int free = Math.max(0, config.maxActiveRuns() - mapper.activeRuns());
        if (free == 0) return List.of();
        return mapper.claimBatch(Math.min(limit, free), config.leaseSeconds(), config.maxAttempts());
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
        // Local worker slots can stay occupied for minutes; expire queued rows even then.
        mapper.expireQueued();
        return mapper.recover(config.maxAttempts(), config.timeoutSeconds());
    }
}

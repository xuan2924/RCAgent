package io.rcagent.task;

import io.rcagent.common.BusinessException;
import io.rcagent.outbox.OutboundEventRecorder;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Repository
public class MyBatisExecutionStore implements ExecutionStore {
    private final TaskMapper mapper;
    private final SchedulingProperties config;
    private final OutboundEventRecorder events;

    public MyBatisExecutionStore(
            TaskMapper mapper, SchedulingProperties config, OutboundEventRecorder events) {
        this.mapper = mapper;
        this.config = config;
        this.events = events;
    }

    /**
     * Claims up to {@code limit} queued tasks with SKIP LOCKED. The default path takes only
     * per-service advisory locks, so different services are claimed in parallel across nodes. A
     * positive {@code maxGlobalActiveRuns} opts into the exact global cap (and its serialization).
     */
    @Transactional
    public List<RunIdentity> claimBatch(int limit) {
        if (limit < 1) return List.of();
        mapper.expireQueued();
        int globalCap = config.maxGlobalActiveRuns();
        if (globalCap > 0) {
            // The following statement sees rows the previous lock holder committed.
            mapper.lockClaim();
            limit = Math.min(limit, Math.max(0, globalCap - mapper.activeRuns()));
            if (limit == 0) return List.of();
        }
        List<String> services = mapper.queuedServices(limit, config.maxActivePerService());
        if (services.isEmpty()) return List.of();
        // Sorted per-service locks avoid claim-transaction deadlocks without serializing services.
        for (String service : services.stream().sorted().toList()) mapper.lockService(service);
        return mapper.claimBatch(limit, config.maxActivePerService(), services);
    }

    public boolean heartbeat(UUID taskId, UUID runId) {
        return mapper.heartbeat(taskId, runId) == 1;
    }

    @Transactional
    public boolean finish(UUID taskId, UUID runId, String status, String failure) {
        if (!TaskStatus.fromWire(status).isExecutionOutcome())
            throw new IllegalArgumentException("Invalid terminal status");
        // Lock first; the following UPDATE evaluates wall-clock expiry after any lock wait.
        if (mapper.lockExecution(taskId, runId).isEmpty()) return false;
        if (mapper.finish(taskId, runId, status, failure) != 1) return false;
        if ("COMPLETED".equals(status)) {
            // replay_safe=false can turn the requested completion into NEEDS_ATTENTION; only an
            // actually published run may enqueue the outbound event.
            TaskView finished = mapper.find(taskId).orElseThrow(MyBatisExecutionStore::vanished);
            if ("COMPLETED".equals(finished.status())) events.reportPublished(taskId, runId);
        }
        return true;
    }

    private static IllegalStateException vanished() {
        return new IllegalStateException("Finished task disappeared inside its transaction");
    }

    public void cancel(UUID taskId) {
        if (mapper.cancel(taskId) == 0) {
            String state =
                    mapper.status(taskId)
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
        return mapper.recover();
    }
}

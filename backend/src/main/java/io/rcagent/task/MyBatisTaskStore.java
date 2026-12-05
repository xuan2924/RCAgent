package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Repository
public class MyBatisTaskStore implements TaskAdmission {
    private final TaskMapper mapper;

    private final SchedulingProperties config;

    public MyBatisTaskStore(TaskMapper mapper, SchedulingProperties config) {
        this.config = config;
        this.mapper = mapper;
    }

    public Optional<TaskReceipt> findManual(String actor, String requestId) {
        return mapper.findManual(actor, requestId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public TaskView insertManual(TaskView task, String requestId, String digest) {
        mapper.lockAdmission();
        var existing = mapper.findManual(task.createdBy(), requestId);
        if (existing.isPresent()) {
            existing.get().requireSameIntent(digest);
            return mapper.find(existing.get().id()).orElseThrow();
        }
        if (mapper.countOpen("MANUAL") >= config.manualMaxOpen())
            throw new BusinessException(
                    "MANUAL_QUEUE_FULL", "手动诊断队列已满", HttpStatus.TOO_MANY_REQUESTS);
        mapper.insertManual(
                TaskInputSnapshot.capture(task, List.of()),
                requestId,
                digest,
                config.queueTimeoutSeconds());
        return task;
    }

    @Transactional
    public void insertMany(List<TaskInputSnapshot> tasks) {
        if (tasks.size() > 50) throw new IllegalArgumentException("Task batch exceeds 50 entries");
        var batch = List.copyOf(tasks);
        if (batch.isEmpty()) return;
        mapper.lockAdmission();
        if (mapper.countOpen("ALERT") + batch.size() > config.alertMaxOpen())
            throw new BusinessException(
                    "ALERT_QUEUE_FULL", "告警诊断队列已满，请重试整批", HttpStatus.SERVICE_UNAVAILABLE);
        if (mapper.insertMany(batch, config.queueTimeoutSeconds()) != batch.size())
            throw new DataIntegrityViolationException("Alert task batch row count mismatch");
    }

    /** Takes the transaction-scoped admission lock that {@link #insertMany} also takes; re-entrant within a transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAdmission() {
        mapper.lockAdmission();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<TaskView> lockMany(Set<UUID> ids) {
        if (ids.size() > 100)
            throw new IllegalArgumentException("Task lock budget exceeds 100 entries");
        return ids.isEmpty() ? List.of() : mapper.lockMany(Set.copyOf(ids));
    }

    public Optional<TaskView> find(UUID id) {
        return mapper.find(id);
    }

    public List<TaskView> list(UUID before, int limit) {
        return mapper.list(before, limit);
    }
}

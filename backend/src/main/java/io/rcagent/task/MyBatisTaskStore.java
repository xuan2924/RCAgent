package io.rcagent.task;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Repository
public class MyBatisTaskStore implements TaskStore {
    private final TaskMapper mapper;

    public MyBatisTaskStore(TaskMapper mapper) {
        this.mapper = mapper;
    }

    public Optional<ManualReceipt> findManual(String actor, String requestId) {
        return mapper.findManual(actor, requestId);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void insertManual(TaskView task, String requestId, String digest) {
        mapper.insertManual(TaskInputSnapshot.capture(task, List.of()), requestId, digest);
        mapper.enqueue(UUID.randomUUID(), task.id());
    }

    @Transactional
    public void insert(TaskView task) {
        mapper.insert(task);
        mapper.enqueue(UUID.randomUUID(), task.id());
    }

    @Transactional
    public void insertMany(List<TaskInputSnapshot> tasks) {
        if (tasks.size() > 50) throw new IllegalArgumentException("Task batch exceeds 50 entries");
        var batch = List.copyOf(tasks);
        if (batch.isEmpty()) return;
        if (mapper.insertMany(batch) != batch.size() || mapper.enqueueMany(batch.stream().map(TaskInputSnapshot::task).toList()) != batch.size())
            throw new org.springframework.dao.DataIntegrityViolationException(
                    "Task/outbox batch row count mismatch");
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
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

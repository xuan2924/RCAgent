package io.rcagent.task;

import java.util.*;

public interface TaskStore {
    record ManualReceipt(UUID id, String digest) {}
    Optional<ManualReceipt> findManual(String actor, String requestId);
    void insertManual(TaskView task, String requestId, String digest);
    void insert(TaskView task);

    void insertMany(List<TaskInputSnapshot> tasks);

    List<TaskView> lockMany(Set<UUID> ids);

    Optional<TaskView> find(UUID id);

    List<TaskView> list(UUID before, int limit);
}

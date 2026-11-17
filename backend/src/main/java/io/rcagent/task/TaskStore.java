package io.rcagent.task;

import java.util.*;

public interface TaskStore {
    void insert(TaskView task);

    void insertMany(List<TaskView> tasks);

    List<TaskView> lockMany(Set<UUID> ids);

    Optional<TaskView> find(UUID id);

    List<TaskView> list(UUID before, int limit);
}

package io.rcagent.task;

import java.time.Instant;
import java.util.*;

public interface TaskStore {
    void insert(TaskView task);
    Optional<TaskView> find(UUID id);
    List<TaskView> list(UUID before, int limit);
}

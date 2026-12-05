package io.rcagent.task;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Narrow admission contract used by alert intake to lock and create tasks in one transaction. */
public interface TaskAdmission {
    void lockAdmission();

    List<TaskView> lockMany(Set<UUID> ids);

    void insertMany(List<TaskInputSnapshot> tasks);
}

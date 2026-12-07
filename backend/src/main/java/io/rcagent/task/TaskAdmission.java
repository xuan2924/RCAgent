package io.rcagent.task;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Narrow admission contract used by alert intake to lock and create tasks in one transaction. */
public interface TaskAdmission {
    /** Takes the admission lock for one source type (MANUAL / ALERT); independent quotas never serialize each other. */
    void lockAdmission(String sourceType);

    List<TaskView> lockMany(Set<UUID> ids);

    void insertMany(List<TaskInputSnapshot> tasks);
}

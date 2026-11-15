package io.rcagent.task;

import java.util.UUID;

@FunctionalInterface
public interface TaskNotification {
    /** Returns only after durable broker acknowledgement, or throws on failure/uncertainty. */
    void send(UUID taskId);
}

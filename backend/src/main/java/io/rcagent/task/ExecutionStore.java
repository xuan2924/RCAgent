package io.rcagent.task;

import java.util.*;

public interface ExecutionStore {
    void cancel(UUID taskId);

    boolean heartbeat(UUID taskId, UUID runId);

    boolean finish(UUID taskId, UUID runId, String status, String failure);
}

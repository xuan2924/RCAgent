package io.rcagent.task;

import java.util.*;

public interface ExecutionStore {
    void cancel(UUID id);

    boolean heartbeat(UUID id, UUID token);

    boolean finish(UUID id, UUID token, String status, String failure);
}

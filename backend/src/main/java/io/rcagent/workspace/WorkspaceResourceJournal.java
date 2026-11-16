package io.rcagent.workspace;

import java.util.UUID;

/** Must be durable before Docker mutation; resource lookup/cleanup never relies on a prefix scan. */
public interface WorkspaceResourceJournal {
    void reserve(UUID task,UUID run,UUID operation,String name);
    void beginCreate(UUID operation);
    boolean creationStarted(UUID operation);
    void created(UUID operation,String containerId);
    void cleaned(UUID operation,String containerId);
    void cleanupPending(UUID operation,String containerId);
}

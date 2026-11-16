package io.rcagent.workspace;

import java.util.UUID;

/** Isolated data-plane execution seam. A future real-environment adapter is not implemented or selectable. */
public interface WorkspaceExecutor {
    record Result(Integer exitCode,String stdout,String stderr,boolean truncated,String termination,boolean cleaned) {}
    Result execute(UUID task,UUID run,UUID operation,WorkspaceOperation request,Runnable active);
}

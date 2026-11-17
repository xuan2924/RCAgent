package io.rcagent.workspace;

import org.slf4j.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class WorkspaceMaintenance {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceMaintenance.class);
    private final WorkspaceService workspace;

    public WorkspaceMaintenance(WorkspaceService workspace) {
        this.workspace = workspace;
    }

    @Scheduled(fixedDelay = 30000, scheduler = "workspaceCleanupScheduler")
    public void cleanup() {
        try {
            workspace.cleanupExpired();
        } catch (RuntimeException problem) {
            log.warn("Workspace cleanup deferred ({})", problem.getClass().getSimpleName());
        }
    }
}

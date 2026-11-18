package io.rcagent.workspace;

import io.rcagent.agent.AgentMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/tasks/{task}/workspace")
public class WorkspaceController {
    public record Import(String path, String content, boolean confirmed) {}

    public record Confirmation(boolean confirmed) {}

    public record Operation(
            UUID id,
            UUID runId,
            String kind,
            String path,
            String request,
            String state,
            String cleanupState,
            String result,
            Instant createdAt,
            boolean requiresApproval) {}

    public record Session(UUID runId, String state, Instant expiresAt) {}

    public record View(
            boolean enabled,
            boolean available,
            String disabledReason,
            boolean hasMaterials,
            boolean hasOperations,
            boolean materialsFrozen,
            List<WorkspaceStore.MaterialView> materials,
            List<Operation> operations,
            List<Session> sessions) {}

    private final WorkspaceService workspace;
    private final TaskService tasks;
    private final AgentMapper audit;

    public WorkspaceController(WorkspaceService workspace, TaskService tasks, AgentMapper audit) {
        this.workspace = workspace;
        this.tasks = tasks;
        this.audit = audit;
    }

    @GetMapping
    public View view(@PathVariable UUID task) {
        tasks.get(task);
        var materials = workspace.materials(task);
        var operations =
                workspace.operations(task).stream()
                        .map(
                                row ->
                                        new Operation(
                                                row.id(),
                                                row.runId(),
                                                row.kind(),
                                                row.path(),
                                                row.request(),
                                                row.state(),
                                                row.cleanupState(),
                                                row.result(),
                                                row.createdAt(),
                                                workspace.requiresConfirmation(
                                                        WorkspaceOperation.Kind.valueOf(
                                                                row.kind()))))
                        .toList();
        var capability = workspace.capabilities(!materials.isEmpty(), !operations.isEmpty());
        return new View(
                capability.enabled(),
                capability.available(),
                capability.disabledReason(),
                capability.hasMaterials(),
                capability.hasOperations(),
                workspace.materialsFrozen(task),
                materials,
                operations,
                workspace.sessions(task).stream()
                        .map(row -> new Session(row.runId(), row.state(), row.expiresAt()))
                        .toList());
    }

    @PostMapping("/materials")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void importText(
            @PathVariable UUID task, @RequestBody Import input, Principal principal) {
        if (!input.confirmed()) throw denied();
        workspace.importText(task, input.path(), input.content(), principal.getName());
    }

    @PostMapping("/sessions/{run}/cleanup")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cleanup(
            @PathVariable UUID task,
            @PathVariable UUID run,
            @RequestBody Confirmation input,
            Principal principal) {
        if (!input.confirmed()
                || Set.of("QUEUED", "RUNNING", "WAITING_APPROVAL")
                        .contains(tasks.get(task).status())
                || !workspace.hasSession(task, run)) throw denied();
        audit.event(
                task,
                run,
                "WORKSPACE_CLEANUP_CONFIRMED",
                "管理员 " + principal.getName() + " 显式重试已登记工作区资源清理；不重放命令");
        workspace.cleanup(task, run);
    }

    private static BusinessException denied() {
        return new BusinessException(
                "WORKSPACE_CONFIRMATION_REQUIRED", "须明确确认且不得清理活动诊断资源", HttpStatus.CONFLICT);
    }
}

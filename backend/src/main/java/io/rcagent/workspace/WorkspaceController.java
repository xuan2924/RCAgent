package io.rcagent.workspace;

import io.rcagent.agent.AgentMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;
import java.security.Principal;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tasks/{task}/workspace")
public class WorkspaceController {
    public record Import(String path,String content,boolean confirmed) {}
    public record Confirmation(boolean confirmed) {}
    public record Operation(UUID id,UUID runId,String kind,String path,String request,String state,String cleanupState,String result,Instant createdAt) {}
    public record Session(UUID runId,String state,Instant expiresAt) {}
    public record NetworkResource(UUID operationId,UUID runId,String target,String pinnedIpv4,String networkName,String networkId,String proxyName,String proxyId,String state) {}
    public record View(boolean enabled,boolean materialsFrozen,List<WorkspaceMaterials.View> materials,List<Operation> operations,List<Session> sessions,Set<String> networkTargets,List<NetworkResource> networks) {}
    private final WorkspaceProperties settings;
    private final WorkspaceMaterials materials;
    private final WorkspaceMapper operations;
    private final WorkspaceSessionMapper sessions;
    private final WorkspaceService workspace;
    private final TaskService tasks;
    private final AgentMapper audit;
    private final WorkspaceNetworkMapper networks;
    public WorkspaceController(WorkspaceProperties settings,WorkspaceMaterials materials,WorkspaceMapper operations,WorkspaceSessionMapper sessions,WorkspaceService workspace,TaskService tasks,AgentMapper audit,WorkspaceNetworkMapper networks) {
        this.settings=settings; this.materials=materials; this.operations=operations; this.sessions=sessions; this.workspace=workspace; this.tasks=tasks; this.audit=audit; this.networks=networks;
    }
    @GetMapping public View view(@PathVariable UUID task) {
        tasks.get(task);
        return new View(settings.enabled(),sessions.hasSession(task),materials.list(task),operations.list(task).stream().map(row -> new Operation(
            row.id(),row.runId(),row.kind(),row.path(),row.request(),row.state(),row.cleanupState(),row.result(),row.createdAt())).toList(),
            sessions.list(task).stream().map(row -> new Session(row.runId(),row.state(),row.expiresAt())).toList(),settings.networkTargets(),networks.list(task).stream().map(row -> new NetworkResource(row.operationId(),row.runId(),row.target(),row.pinnedIpv4(),row.networkName(),row.networkId(),row.proxyName(),row.proxyId(),row.state())).toList());
    }
    @PostMapping("/materials") public void importText(@PathVariable UUID task,@RequestBody Import input,Principal principal) {
        if(!input.confirmed()) throw denied();
        materials.importText(task,input.path(),input.content(),principal.getName());
    }
    @PostMapping("/sessions/{run}/cleanup") public void cleanup(@PathVariable UUID task,@PathVariable UUID run,@RequestBody Confirmation input,Principal principal) {
        if(!input.confirmed() || Set.of("QUEUED","RUNNING","WAITING_APPROVAL").contains(tasks.get(task).status()) || sessions.find(task,run).isEmpty()) throw denied();
        audit.event(task,run,"WORKSPACE_CLEANUP_CONFIRMED","管理员 "+principal.getName()+" 显式重试已登记工作区资源清理；不重放命令");
        workspace.cleanup(task,run);
    }
    private static BusinessException denied() { return new BusinessException("WORKSPACE_CONFIRMATION_REQUIRED","须明确确认且不得清理活动诊断资源",HttpStatus.CONFLICT); }
}

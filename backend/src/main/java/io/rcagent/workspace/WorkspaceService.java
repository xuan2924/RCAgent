package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.agent.*;
import io.rcagent.common.BusinessException;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class WorkspaceService {
    private final WorkspaceProperties settings;
    private final MyBatisWorkspaceJournal journal;
    private final WorkspaceSessionStore store;
    private final DockerWorkspaceSessions sessions;
    private final DockerWorkspaceExecutor executor;
    private final ObjectMapper json;
    private final WorkspaceMapper operations;
    private final DockerWorkspaceNetwork networks;
    public WorkspaceService(WorkspaceProperties settings,MyBatisWorkspaceJournal journal,WorkspaceSessionStore store,DockerWorkspaceSessions sessions,DockerWorkspaceExecutor executor,ObjectMapper json,WorkspaceMapper operations,DockerWorkspaceNetwork networks) {
        this.settings=settings; this.journal=journal; this.store=store; this.sessions=sessions; this.executor=executor; this.json=json; this.operations=operations; this.networks=networks;
    }
    public DiagnosticTools wrap(UUID task,UUID run,DiagnosticTools delegate) {
        return (scope,call,active) -> {
            if(!call.name().equals("workspace")) return delegate.execute(scope,call,active);
            if(!settings.enabled()) throw invalid("WORKSPACE_DISABLED");
            WorkspaceOperation operation=parse(call.arguments());
            if(operation.networkTarget()!=null) new WorkspaceNetworkPolicy(settings.networkTargets()).requireAllowed(operation.networkTarget());
            UUID id=UUID.randomUUID();
            active.run(); journal.prepare(task,run,id,operation);
            WorkspaceExecutor.Result result;
            try {
                sessions.ensure(task,run,active);
                result=executor.execute(task,run,id,operation,active);
            } catch(RuntimeException failure) {
                result=new WorkspaceExecutor.Result(null,"","",true,"EXECUTION_UNCERTAIN",false);
                journal.finish(task,run,id,result); throw failure;
            }
            journal.finish(task,run,id,result);
            active.run();
            if(!result.cleaned() || !Set.of("EXITED","OUTPUT_LIMIT","TIMEOUT","MEMORY_LIMIT").contains(result.termination())) throw invalid("WORKSPACE_RESULT_UNCERTAIN");
            try {
                return new DiagnosticTools.Result("WORKSPACE",json.writeValueAsString(Map.of("operationId",id,"path",operation.path().value(),"result",result,
                    "notice","隔离材料分析输出，不是当前遥测观测；生成脚本不等于获准执行")),false,Set.of());
            } catch(java.io.IOException invalid) { throw invalid("WORKSPACE_RESULT_INVALID"); }
        };
    }
    public void cleanup(UUID task,UUID run) {
        if(settings.enabled()) {
            var session=store.find(task,run);
            if(session.isEmpty() || session.get().state().equals("CLEANED")) return;
            store.state(run,"CLEANUP_PENDING");
            var pending=operations.pendingCleanup(task,run);
            pending.ifPresent(row -> operations.cleanup(row.id(),row.containerId(),"PENDING"));
            boolean jobsCleaned=pending.isEmpty() || executor.cleanupRegistered(pending.get());
            var network=networks.pending(task,run);
            boolean networkCleaned=network.isEmpty() || networks.cleanup(network.get().operationId());
            if(!jobsCleaned || !networkCleaned || operations.pendingCleanup(task,run).isPresent() || networks.pending(task,run).isPresent()) return;
            sessions.cleanup(session.get());
        }
    }
    public void cleanupExpired() {
        if(settings.enabled()) store.expired().stream().findFirst().ifPresent(session -> cleanup(session.taskId(),session.runId()));
    }
    private WorkspaceOperation parse(String input) {
        try {
            var node=json.readTree(input);
            if(node==null || !node.isObject() || node.size()<2 || node.size()>5) throw invalid("WORKSPACE_INPUT_INVALID");
            var allowed=Set.of("kind","path","input","seconds","networkTarget");
            node.fieldNames().forEachRemaining(name -> { if(!allowed.contains(name)) throw invalid("WORKSPACE_INPUT_INVALID"); });
            if(!node.path("kind").isTextual() || !node.path("path").isTextual() || node.has("input") && !node.get("input").isTextual()
                || node.has("seconds") && !node.get("seconds").isInt() || node.has("networkTarget") && !node.get("networkTarget").isTextual()) throw invalid("WORKSPACE_INPUT_INVALID");
            return new WorkspaceOperation(WorkspaceOperation.Kind.valueOf(node.get("kind").textValue()),new WorkspacePath(node.get("path").textValue()),
                node.has("input")?node.get("input").textValue():null,node.has("seconds")?node.get("seconds").intValue():10,node.has("networkTarget")?node.get("networkTarget").textValue():null);
        } catch(java.io.IOException | IllegalArgumentException malformed) { throw invalid("WORKSPACE_INPUT_INVALID"); }
    }
    private static BusinessException invalid(String code) { return new BusinessException(code,"工作区能力不可用、参数不合法或执行须人工核对",HttpStatus.CONFLICT); }
}

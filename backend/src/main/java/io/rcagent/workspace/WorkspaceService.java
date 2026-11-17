package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.*;
import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/** Workspace use cases; the store owns durable facts and the sandbox owns all Docker calls. */
@Service
public class WorkspaceService {
    public record Capabilities(
            boolean enabled,
            boolean available,
            String disabledReason,
            boolean hasMaterials,
            boolean hasOperations) {}

    private final WorkspaceProperties settings;
    private final WorkspaceStore store;
    private final WorkspaceSandbox sandbox;
    private final ObjectMapper json;

    public WorkspaceService(
            WorkspaceProperties settings,
            WorkspaceStore store,
            WorkspaceSandbox sandbox,
            ObjectMapper json) {
        this.settings = settings;
        this.store = store;
        this.sandbox = sandbox;
        this.json = json;
    }

    public boolean isEnabled() {
        return settings.enabled();
    }

    public boolean requiresConfirmation(WorkspaceOperation.Kind kind) {
        return Objects.requireNonNull(kind).requiresApproval();
    }

    public Capabilities capabilities(boolean hasMaterials, boolean hasOperations) {
        // Availability expresses deployment policy, not a Docker health probe; historical materials
        // remain visible when disabled.
        return new Capabilities(
                isEnabled(),
                isEnabled(),
                isEnabled() ? null : "WORKSPACE_DISABLED",
                hasMaterials,
                hasOperations);
    }

    public List<WorkspaceStore.MaterialView> materials(UUID task) {
        return store.materials(task);
    }

    public List<WorkspaceMapper.Row> operations(UUID task) {
        return store.operations(task);
    }

    public List<WorkspaceSessionMapper.Session> sessions(UUID task) {
        return store.sessions(task);
    }

    public boolean materialsFrozen(UUID task) {
        return store.hasSession(task);
    }

    public boolean hasSession(UUID task, UUID run) {
        return store.find(task, run).isPresent();
    }

    public void importText(UUID task, String path, String content, String actor) {
        store.importText(task, path, content, actor);
    }

    /**
     * ApprovalGate must apply requiresConfirmation to these same strictly parsed parameters before
     * execution.
     */
    public DiagnosticTools tool(UUID task, UUID run) {
        return (scope, call, active) -> {
            if (!call.name().equals("workspace")) throw invalid("AGENT_TOOL_DENIED");
            if (!isEnabled()) throw invalid("WORKSPACE_DISABLED");
            WorkspaceOperation operation = parse(call.arguments());
            UUID id = UUID.randomUUID();
            active.run();
            store.prepare(task, run, id, operation);
            WorkspaceSandbox.Result result;
            try {
                sandbox.ensure(task, run, active);
                result = sandbox.execute(task, run, id, operation, active);
            } catch (RuntimeException failure) {
                result =
                        new WorkspaceSandbox.Result(
                                null, "", "", true, "EXECUTION_UNCERTAIN", false);
                store.finish(task, run, id, result);
                throw failure;
            }
            store.finish(task, run, id, result);
            active.run();
            if (!result.cleaned()
                    || !Set.of("EXITED", "OUTPUT_LIMIT", "TIMEOUT", "MEMORY_LIMIT")
                            .contains(result.termination()))
                throw invalid("WORKSPACE_RESULT_UNCERTAIN");
            try {
                return new DiagnosticTools.Result(
                        "WORKSPACE",
                        json.writeValueAsString(
                                Map.of(
                                        "operationId",
                                        id,
                                        "path",
                                        operation.path().value(),
                                        "result",
                                        result,
                                        "notice",
                                        "隔离材料分析输出，不是当前遥测观测；生成脚本不等于获准执行")),
                        false,
                        Set.of());
            } catch (java.io.IOException invalid) {
                throw invalid("WORKSPACE_RESULT_INVALID");
            }
        };
    }

    public void cleanup(UUID task, UUID run) {
        if (!isEnabled()) return;
        var session = store.find(task, run);
        if (session.isEmpty() || session.get().state().equals("CLEANED")) return;
        store.state(run, "CLEANUP_PENDING");
        var pending = store.pendingCleanup(task, run);
        pending.ifPresent(row -> store.cleanupPending(row.id(), row.containerId()));
        boolean jobsCleaned = pending.isEmpty() || sandbox.cleanupRegistered(pending.get());
        if (!jobsCleaned || store.pendingCleanup(task, run).isPresent()) return;
        sandbox.cleanup(session.get());
    }

    public void cleanupExpired() {
        if (isEnabled())
            store.expired().forEach(session -> cleanup(session.taskId(), session.runId()));
    }

    public WorkspaceOperation parse(String input) {
        try {
            var node = json.readTree(input);
            if (node == null || !node.isObject() || node.size() < 2 || node.size() > 4)
                throw malformed();
            var allowed = Set.of("kind", "path", "input", "seconds");
            node.fieldNames()
                    .forEachRemaining(
                            name -> {
                                if (!allowed.contains(name)) throw malformed();
                            });
            if (!node.path("kind").isTextual()
                    || !node.path("path").isTextual()
                    || node.has("input") && !node.get("input").isTextual()
                    || node.has("seconds") && !node.get("seconds").isInt()) throw malformed();
            return new WorkspaceOperation(
                    WorkspaceOperation.Kind.valueOf(node.get("kind").textValue()),
                    new WorkspacePath(node.get("path").textValue()),
                    node.has("input") ? node.get("input").textValue() : null,
                    node.has("seconds") ? node.get("seconds").intValue() : 10);
        } catch (java.io.IOException | IllegalArgumentException malformed) {
            throw malformed();
        }
    }

    private static BusinessException malformed() {
        return new BusinessException(
                "WORKSPACE_INPUT_INVALID", "工作区参数无效；仅支持离线操作", HttpStatus.BAD_REQUEST);
    }

    private static BusinessException invalid(String code) {
        return new BusinessException(code, "工作区能力不可用或执行须人工核对", HttpStatus.CONFLICT);
    }
}

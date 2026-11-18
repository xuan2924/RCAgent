package io.rcagent.workspace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.AgentMapper;
import io.rcagent.common.*;
import io.rcagent.task.SchedulingProperties;
import io.rcagent.task.TaskMapper;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** Durable workspace facts; transactions never include Docker calls. */
@Repository
public class WorkspaceStore {
    public record MaterialView(String path, int bytes, String actor, Instant importedAt) {}

    public record Reserved(
            WorkspaceSessionMapper.Session session,
            boolean create,
            List<WorkspaceSessionMapper.Material> materials) {}

    private final WorkspaceMapper mapper;
    private final WorkspaceSessionMapper sessions;
    private final AgentMapper leases;
    private final TaskMapper tasks;
    private final SchedulingProperties scheduling;
    private final ObjectMapper json;

    private final org.springframework.context.ApplicationEventPublisher events;

    public WorkspaceStore(
            WorkspaceMapper mapper,
            WorkspaceSessionMapper sessions,
            AgentMapper leases,
            TaskMapper tasks,
            SchedulingProperties scheduling,
            ObjectMapper json, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.mapper = mapper;
        this.sessions = sessions;
        this.leases = leases;
        this.tasks = tasks;
        this.scheduling = scheduling;
        this.json = json;
    }

    public List<MaterialView> materials(UUID task) {
        if (tasks.find(task).isEmpty()) throw failure("TASK_NOT_FOUND");
        return sessions.materials(task).stream()
                .map(
                        file ->
                                new MaterialView(
                                        file.path(),
                                        file.byteLength(),
                                        file.actor(),
                                        file.createdAt()))
                .toList();
    }

    @Transactional
    public void importText(UUID task, String path, String content, String actor) {
        var target = new WorkspacePath(path);
        target.file();
        if (!path.startsWith("materials/") || content == null || content.length() > 16000)
            throw failure("WORKSPACE_MATERIAL_INVALID");
        if (tasks.lockMany(Set.of(task)).isEmpty()) throw failure("TASK_NOT_FOUND");
        if (sessions.hasSession(task)) throw failure("WORKSPACE_MATERIALS_FROZEN");
        // Redact credentials before durable storage or sandbox exposure.
        byte[] bytes = ObservationRedaction.redact(content).getBytes(StandardCharsets.UTF_8);
        var existing = sessions.materials(task);
        long size =
                existing.stream()
                                .filter(file -> !file.path().equals(path))
                                .mapToLong(WorkspaceSessionMapper.Material::byteLength)
                                .sum()
                        + bytes.length;
        long count = existing.stream().filter(file -> !file.path().equals(path)).count() + 1;
        if (bytes.length > 65536 || size > 262144 || count > 64)
            throw failure("WORKSPACE_MATERIAL_LIMIT");
        sessions.addMaterial(
                task, path, Base64.getEncoder().encodeToString(bytes), bytes.length, actor);
    }

    public boolean hasSession(UUID task) {
        return sessions.hasSession(task);
    }

    public List<WorkspaceMapper.Row> operations(UUID task) {
        return mapper.list(task);
    }

    public List<WorkspaceSessionMapper.Session> sessions(UUID task) {
        return sessions.list(task);
    }

    public Optional<WorkspaceMapper.Row> pendingCleanup(UUID task, UUID run) {
        return mapper.pendingCleanup(task, run);
    }

    /** Caller applies the operation's approval policy before recording execution intent. */
    @Transactional
    public void prepare(UUID task, UUID run, UUID operation, WorkspaceOperation request) {
        active(task, run);
        // Even reads allocate resources. Keep the replay guard until their outcome and cleanup are
        // known.
        if (mapper.unsafe(task, run) != 1) throw failure("LEASE_LOST");
        mapper.prepare(
                operation,
                task,
                run,
                request.kind().name(),
                request.path().value(),
                ObservationRedaction.redact(encode(request.auditRequest())));
        leases.event(
                task,
                run,
                "WORKSPACE_PREPARED",
                operation
                        + " "
                        + request.kind()
                        + " "
                        + request.path().value()
                        + "；资源与执行结果未确认前不可自动恢复");
        events.publishEvent(new io.rcagent.agent.TaskEventCreated(task));
    }

    @Transactional
    public void reserve(UUID task, UUID run, UUID operation, String name) {
        active(task, run);
        if (!("rcagent-job-" + operation).equals(name)
                || mapper.reserve(task, run, operation, name) != 1)
            throw failure("WORKSPACE_RESERVATION_CONFLICT");
    }

    @Transactional
    public void beginCreate(UUID operation) {
        if (mapper.beginCreate(operation) != 1) throw failure("WORKSPACE_RESERVATION_CONFLICT");
    }

    @Transactional
    public boolean cleanUnstarted(UUID operation) {
        return mapper.cleanUnstarted(operation) == 1;
    }

    @Transactional
    public void created(UUID operation, String containerId) {
        if (containerId == null
                || containerId.isBlank()
                || containerId.length() > 128
                || mapper.created(operation, containerId) != 1)
            throw failure("WORKSPACE_RESOURCE_CONFLICT");
    }

    @Transactional
    public void cleaned(UUID operation, String containerId) {
        if (mapper.cleanup(operation, containerId, "CLEANED") != 1)
            throw failure("WORKSPACE_CLEANUP_CONFLICT");
    }

    @Transactional
    public void cleanupPending(UUID operation, String containerId) {
        mapper.cleanup(operation, containerId, "PENDING");
    }

    @Transactional
    public void finish(UUID task, UUID run, UUID operation, WorkspaceSandbox.Result result) {
        boolean known =
                result.cleaned()
                        && Set.of("EXITED", "OUTPUT_LIMIT", "TIMEOUT", "MEMORY_LIMIT")
                                .contains(result.termination());
        if (mapper.finish(operation, task, run, encode(result), known ? "COMPLETED" : "UNCERTAIN")
                != 1) throw failure("WORKSPACE_RESULT_CONFLICT");
        if (known) mapper.safe(task, run);
    }

    @Transactional
    public Reserved reserve(UUID task, UUID run) {
        if (leases.active(task, run, scheduling.timeoutSeconds(), true).isEmpty()
                || leases.active(task, run, scheduling.timeoutSeconds(), false).isEmpty())
            throw sessionFailure();
        var existing = sessions.find(task, run);
        if (existing.isPresent()) {
            if (!existing.get().state().equals("READY")) throw sessionFailure();
            return new Reserved(existing.get(), false, List.of());
        }
        var spec = new WorkspaceContainerSpec(task, run);
        if (sessions.reserve(
                        task,
                        run,
                        "rcagent-holder-" + run,
                        spec.materialsVolume(),
                        spec.artifactsVolume())
                != 1) throw sessionFailure();
        return new Reserved(
                sessions.find(task, run).orElseThrow(WorkspaceStore::sessionFailure),
                true,
                sessions.materials(task));
    }

    @Transactional
    public void anchor(UUID run, String id) {
        if (sessions.anchor(run, id) != 1) throw sessionFailure();
    }

    @Transactional
    public void state(UUID run, String state) {
        if (!Set.of("READY", "CLEANUP_PENDING", "CLEANED").contains(state)
                || sessions.state(run, state) != 1) throw sessionFailure();
    }

    public Optional<WorkspaceSessionMapper.Session> find(UUID task, UUID run) {
        return sessions.find(task, run);
    }

    /**
     * Single-table batch queries; missing tasks and replaced/expired leases make sessions
     * reclaimable.
     */
    public List<WorkspaceSessionMapper.Session> expired() {
        var candidates = sessions.expired();
        if (candidates.isEmpty()) return List.of();
        var taskIds =
                candidates.stream()
                        .map(WorkspaceSessionMapper.Session::taskId)
                        .collect(java.util.stream.Collectors.toSet());
        var owners = new HashMap<UUID, WorkspaceSessionMapper.Owner>();
        sessions.owners(taskIds).forEach(owner -> owners.put(owner.id(), owner));
        // Rotate checked candidates as well as failed cleanup attempts so active sessions cannot
        // starve older orphans.
        sessions.checked(
                candidates.stream()
                        .map(WorkspaceSessionMapper.Session::runId)
                        .collect(java.util.stream.Collectors.toSet()));
        return candidates.stream()
                .filter(
                        session -> {
                            var owner = owners.get(session.taskId());
                            return session.state().equals("CLEANUP_PENDING")
                                    || owner == null
                                    || session.expiresAt().compareTo(owner.now()) <= 0
                                    || !session.runId().equals(owner.leaseToken())
                                    || !Set.of("RUNNING", "WAITING_APPROVAL")
                                            .contains(owner.status())
                                    || owner.leaseUntil() == null
                                    || owner.leaseUntil().compareTo(owner.now()) <= 0;
                        })
                .toList();
    }

    private void active(UUID task, UUID run) {
        if (Thread.currentThread().isInterrupted()
                || leases.active(task, run, scheduling.timeoutSeconds(), true).isEmpty()
                || leases.active(task, run, scheduling.timeoutSeconds(), false).isEmpty())
            throw failure("LEASE_LOST");
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException invalid) {
            throw failure("WORKSPACE_RECORD_INVALID");
        }
    }

    static BusinessException sessionFailure() {
        return failure("WORKSPACE_SESSION_UNAVAILABLE");
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "工作区材料、操作记录或租约无效；不会自动重放", HttpStatus.CONFLICT);
    }
}

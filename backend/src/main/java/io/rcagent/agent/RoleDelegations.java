package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.springframework.http.HttpStatus;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One coordinator per parent attempt; persisted child records and shared budgets outlive model
 * turns.
 */
public final class RoleDelegations implements DiagnosticTools {
    private record Request(DiagnosticRole role, String goal, Set<String> tools) {}

    public record Outcome(
            UUID childId,
            DiagnosticRole role,
            String state,
            DiagnosticReport report,
            String failure) {}

    private final Set<DiagnosticRole> used = EnumSet.noneOf(DiagnosticRole.class);
    private final UUID taskId, runId;
    private final AgentSettings settings;
    private final AnalysisContext parent;
    private final DiagnosticTools tools;
    private final AgentJournal journal;
    private final ChildExecutions children;
    private final RoleExecutorPool pool;
    private final RoleModelFactory models;
    private final ObjectMapper json;
    private final ToolAuthorization authorization;

    public RoleDelegations(
            UUID taskId,
            UUID runId,
            AgentSettings settings,
            AnalysisContext parent,
            DiagnosticTools tools,
            AgentJournal journal,
            ChildExecutions children,
            RoleExecutorPool pool,
            RoleModelFactory models,
            ObjectMapper json,
            ToolAuthorization authorization) {
        this.authorization = Objects.requireNonNull(authorization);
        if (parent.child())
            throw new IllegalArgumentException("Children cannot coordinate delegation");
        parent.evidence().requireOwner(taskId, runId);
        this.taskId = taskId;
        this.runId = runId;
        this.settings = settings;
        this.parent = parent;
        this.tools = tools;
        this.journal = journal;
        this.children = children;
        this.pool = pool;
        this.models = models;
        this.json = json;
    }

    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable active) {
        if (!call.name().equals("delegate_roles")) throw failure("AGENT_TOOL_DENIED");
        if (!task.id().equals(taskId) || !parent.allowedTools().contains("delegate_roles"))
            throw failure("AGENT_TOOL_DENIED");
        var requests = parse(call.arguments());
        List<Future<Outcome>> pending = new ArrayList<>();
        List<Outcome> outcomes = new ArrayList<>();
        try {
            for (var request : requests) {
                active.run();
                UUID child = children.begin(taskId, runId, request.role(), request.goal());
                used.add(request.role());
                try {
                    pending.add(pool.submit(() -> analyze(child, request)));
                } catch (RejectedExecutionException busy) {
                    children.finish(taskId, runId, child, null, "CHILD_CAPACITY");
                    outcomes.add(
                            new Outcome(child, request.role(), "FAILED", null, "CHILD_CAPACITY"));
                }
            }
            for (var future : pending) {
                while (true) {
                    active.run();
                    try {
                        outcomes.add(future.get(200, TimeUnit.MILLISECONDS));
                        break;
                    } catch (TimeoutException waiting) {
                        /* Bounded polling propagates persisted cancellation while children perform I/O. */
                    }
                }
            }
            active.run();
            return new Result(
                    "ROLE_SUMMARIES",
                    json.writeValueAsString(
                            Map.of(
                                    "children",
                                    outcomes,
                                    "notice",
                                    "子角色结论不是最终报告；引用共享账本中原始观测证据，部分失败不等于无异常。")),
                    false,
                    Set.of());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure("AGENT_INTERRUPTED");
        } catch (ExecutionException e) {
            throw failure("CHILD_EXECUTION_FAILED");
        } catch (JsonProcessingException e) {
            throw failure("CHILD_RESULT_INVALID");
        } finally {
            for (var future : pending) if (!future.isDone()) future.cancel(true);
        }
    }

    private Outcome analyze(UUID child, Request request) {
        var report = new AtomicReference<DiagnosticReport>();
        AgentJournal scoped =
                new AgentJournal() {
                    public void modelStart(UUID id,UUID task,UUID run,String ignored,UUID unused,int round,String mode) { journal.modelStart(id,task,run,request.role().name(),child,round,mode); }
                    public void modelFinish(UUID id,String state,DiagnosticModel.Usage usage,long ms) { journal.modelFinish(id,state,usage,ms); }
                    public void event(UUID task,UUID run,String type,String summary,UUID invocation) { journal.event(task,run,type,request.role()+" "+child+"："+summary,invocation); }
                    public TaskView checkActive(UUID task, UUID run) {
                        return journal.checkActive(task, run);
                    }

                    public java.util.List<AgentJournal.AlertContext> alertContext(UUID task) {
                        return java.util.List.of();
                    }

                    public void event(UUID task, UUID run, String type, String summary) {
                        journal.event(
                                task,
                                run,
                                type.equals("REPORT_DRAFT") ? "CHILD_REPORT_READY" : type,
                                type.equals("RUN_METRICS") ? summary : request.role()
                                        + " "
                                        + child
                                        + "："
                                        + (type.equals("REPORT_DRAFT") ? "子分析已生成，等待父汇总" : summary));
                    }

                    public UUID evidence(UUID task, UUID run, Result result) {
                        UUID id = journal.evidence(task, run, result);
                        journal.event(
                                task,
                                run,
                                "CHILD_EVIDENCE",
                                request.role() + " " + child + "：" + id);
                        return id;
                    }

                    public UUID evidence(
                            UUID task,
                            UUID run,
                            DiagnosticTools.Result result,
                            boolean checkpoint) {
                        return evidence(task, run, result, checkpoint, null);
                    }

                    public UUID evidence(UUID task, UUID run, Result result, boolean checkpoint, UUID invocation) {
                        UUID id = journal.evidence(task, run, result, checkpoint, invocation);
                        journal.event(
                                task,
                                run,
                                "CHILD_EVIDENCE",
                                request.role() + " " + child + "：" + id);
                        return id;
                    }

                    public Map<UUID, DiagnosticTools.Result> resume(UUID task, UUID run) {
                        throw new UnsupportedOperationException(
                                "Child roles share parent evidence; only the root run adopts"
                                    + " checkpoints");
                    }

                    public void report(UUID task, UUID run, DiagnosticReport value) {
                        journal.checkActive(task, run);
                        parent.evidence().validate(value);
                        report.set(value);
                    }
                };
        try {
            RoleSettings role = settings.roles().get(request.role());
            var limits = role.within(settings.limits());
            var model = models.create(request.role(), request.tools());
            String prompt =
                    settings.systemPrompt(request.tools())
                            + "\n当前为预定义子角色 "
                            + request.role()
                            + "，禁止委派；只使用服务器授予的工具。\n"
                            + role.prompt();
            new DiagnosticRuntime(model, tools, scoped, json, limits, prompt, authorization)
                    .execute(
                            taskId,
                            runId,
                            new AnalysisContext(
                                    parent.evidence(),
                                    parent.budget(),
                                    request.tools(),
                                    true,
                                    request.goal()));
            children.finish(taskId, runId, child, report.get(), null);
            return new Outcome(child, request.role(), "COMPLETED", report.get(), null);
        } catch (RuntimeException problem) {
            String code =
                    problem instanceof BusinessException business
                            ? business.code()
                            : "CHILD_EXECUTION_FAILED";
            // If persistence/lease is unavailable this must propagate, not invent a durable failed
            // record.
            children.finish(taskId, runId, child, null, code);
            return new Outcome(child, request.role(), "FAILED", null, code);
        }
    }

    private List<Request> parse(String arguments) {
        try {
            var args = json.readTree(arguments);
            if (args == null
                    || !args.isObject()
                    || args.size() != 1
                    || !args.path("requests").isArray()
                    || args.path("requests").isEmpty()
                    || args.path("requests").size() > 3) throw failure("AGENT_DELEGATION_INVALID");
            var result = new ArrayList<Request>();
            Set<DiagnosticRole> selected = EnumSet.noneOf(DiagnosticRole.class);
            for (var item : args.get("requests")) {
                if (!item.isObject()
                        || item.size() != 2
                        || !item.path("role").isTextual()
                        || !item.path("goal").isTextual())
                    throw failure("AGENT_DELEGATION_INVALID");
                var role = DiagnosticRole.valueOf(item.get("role").textValue());
                String goal = item.get("goal").textValue();
                if (goal.isBlank()
                        || goal.length() > 2000
                        || used.contains(role)
                        || !selected.add(role)) throw failure("AGENT_DELEGATION_INVALID");
                var allowed = new HashSet<>(settings.roles().get(role).tools());
                allowed.retainAll(parent.allowedTools());
                if (allowed.isEmpty()) throw failure("AGENT_ROLE_DISABLED");
                if (parent.allowedTools().contains("read_evidence")) allowed.add("read_evidence");
                result.add(new Request(role, goal, Set.copyOf(allowed)));
            }
            return List.copyOf(result);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw failure("AGENT_DELEGATION_INVALID");
        }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "子角色委派未能在权限及资源边界内完成", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}

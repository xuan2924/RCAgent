package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.DiagnosticExecutor;

import org.springframework.http.HttpStatus;

import java.util.*;

/** Explicit bounded loop. The model suggests operations, never authorizes them. */
public final class DiagnosticRuntime implements DiagnosticExecutor {
    private final DiagnosticModel model;
    private final DiagnosticTools tools;
    private final AgentJournal journal;
    private final ObjectMapper json;
    private final AgentLimits limits;
    private final PromptAssembler prompts;
    private final ReportParser reports;
    private final ContextBudget contextBudget;
    private final ToolAuthorization authorization;

    public DiagnosticRuntime(
            DiagnosticModel model,
            DiagnosticTools tools,
            AgentJournal journal,
            ObjectMapper json,
            AgentLimits limits,
            String prompt,
            ToolAuthorization authorization) {
        this.authorization = Objects.requireNonNull(authorization);
        this.model = model;
        this.tools = tools;
        this.journal = journal;
        this.json = json;
        this.limits = limits;
        this.prompts = new PromptAssembler(json, prompt);
        this.reports = new ReportParser(json);
        this.contextBudget = new ContextBudget(limits, json);
    }

    public void execute(UUID taskId, UUID runId) {
        execute(
                taskId,
                runId,
                new AnalysisContext(
                        new RunEvidence(taskId, runId),
                        new RunBudget(limits),
                        ToolDefinitions.rootNames(),
                        false,
                        ""));
    }

    public void execute(UUID taskId, UUID runId, AnalysisContext context) {
        var metrics = new Metrics();
        RuntimeException primary = null;
        try {
            diagnose(taskId, runId, context, metrics);
        } catch (RuntimeException e) {
            primary = e;
            throw e;
        } finally {
            try {
                journal.event(taskId, runId, "RUN_METRICS", encode(metrics.summary(context.child())));
            } catch (RuntimeException e) {
                if (primary != null) primary.addSuppressed(e);
                else org.slf4j.LoggerFactory.getLogger(DiagnosticRuntime.class).warn("Run metrics unavailable ({})", e.getClass().getSimpleName());
            }
        }
    }

    private record ModelOutput(String content, List<DiagnosticModel.Call> calls) {}

    private static final class Metrics {
        long modelNs, toolNs, delegationNs;
        int calls, folds, repairs;
        final Map<String, Long> tokens = new LinkedHashMap<>();
        void add(String key, Integer count) { if (count != null) tokens.merge(key, count.longValue(), Long::sum); }
        Map<String, Object> summary(boolean child) {
            var result = new LinkedHashMap<String, Object>(tokens);
            result.put("scope", child ? "CHILD" : "PARENT");
            result.put("delegationWaitMs", delegationNs / 1_000_000);
            result.put("modelMs", modelNs / 1_000_000); result.put("toolMs", toolNs / 1_000_000);
            result.put("toolCalls", (long) calls); result.put("contextCompactions", (long) folds);
            result.put("reportRepairs", (long) repairs);
            return result;
        }
    }

    private void diagnose(UUID taskId, UUID runId, AnalysisContext context, Metrics metrics) {
        context.evidence().requireOwner(taskId, runId);
        Runnable active =
                () -> {
                    if (Thread.currentThread().isInterrupted()) throw failure("AGENT_INTERRUPTED");
                    journal.checkActive(taskId, runId);
                };
        active.run();
        var task = journal.checkActive(taskId, runId);
        context.evidence().initializeService(task.service());
        var messages = new ArrayList<DiagnosticModel.Message>();
        var savedReplies = new LinkedHashMap<Integer, String>();
        List<AgentJournal.AlertContext> alerts =
                context.child() ? List.of() : journal.alertContext(taskId);
        if (!context.child()) journal.resume(taskId, runId).forEach(context.evidence()::restored);
        messages.addAll(prompts.initialMessages(task, context, alerts));
        Set<String> callIds = new HashSet<>();
        int calls = 0;
        boolean reportOnly = false;
        journal.event(taskId, runId, "RUN_STARTED", "开始诊断；覆盖完整性未知");
        for (int round = 0; round < limits.rounds(); round++) {
            metrics.folds += contextBudget.check(messages, savedReplies);
            active.run();
            int remaining = context.budget().modelCall(context.child());
            if (!reportOnly && limits.rounds() > 1 && context.evidence().hasCurrentRunObservationQuery() && (round + 1 == limits.rounds() || remaining == 0)) {
                reportOnly = true;
                journal.event(taskId, runId, "REPORT_ONLY", "最后模型轮次仅生成报告");
            }
            journal.event(taskId, runId, "MODEL_ROUND", context.child() ? "子角色模型调用" : "主角色模型调用");
            DiagnosticModel.Turn turn;
            UUID invocation=UUID.randomUUID();
            journal.modelStart(invocation,taskId,runId,"ROOT",null,round+1,reportOnly?"REPORT_ONLY":"CHAT");
            long began = System.nanoTime();
            try {
                turn = reportOnly ? model.reportOnly(List.copyOf(messages), limits) : model.chat(List.copyOf(messages), limits);
            } catch (RuntimeException | Error failure) {
                journal.modelFinish(invocation,"FAILED",null,(System.nanoTime()-began)/1_000_000);
                throw failure;
            } finally { metrics.modelNs += System.nanoTime() - began; }
            var usage = turn==null ? null : turn.usage();
            journal.modelFinish(invocation,usage==null || usage.totalTokens()==null || usage.inputTokens()==null || usage.outputTokens()==null ? "USAGE_UNKNOWN" : "COMPLETED",usage,(System.nanoTime()-began)/1_000_000);
            if (turn != null && turn.usage() != null) {
                metrics.add("inputTokens", turn.usage().inputTokens());
                metrics.add("outputTokens", turn.usage().outputTokens());
                metrics.add("totalTokens", turn.usage().totalTokens());
            }
            active.run();
            if (turn == null || encode(new ModelOutput(turn.content(), turn.calls())).length() > limits.responseCharacters())
                throw failure("AGENT_RESPONSE_LIMIT");
            if (turn.calls().isEmpty()) {
                // A report cannot substitute for actually querying the data source.
                if (!context.evidence().hasCurrentRunObservationQuery()) throw failure("AGENT_NO_QUERY");
                DiagnosticReport report;
                try {
                    report = reports.parse(turn.content(), context.evidence());
                } catch (BusinessException e) {
                    if (!reports.repairAllowed(e, metrics.repairs, round, limits, context.budget(), context.child())) throw e;
                    metrics.repairs++;
                    if (!reportOnly) journal.event(taskId, runId, "REPORT_ONLY", "纠正报告，仅生成报告");
                    journal.event(taskId, runId, "REPORT_REPAIR_REQUESTED", e.code());
                    messages.add(DiagnosticModel.Message.text("user", prompts.repairMessage(e.code(), context.evidence())));
                    reportOnly = true;
                    continue;
                }
                journal.report(taskId, runId, report);
                journal.event(taskId, runId, "REPORT_DRAFT", "报告已保存；最终发布以任务完成为准");
                return;
            }
            if (reportOnly) throw failure("AGENT_TOOL_BUDGET");
            if (turn.calls().size() > limits.toolCalls() - calls || !context.budget().reserveTools(turn.calls().size())) {
                if (!context.evidence().hasCurrentRunObservationQuery() || round + 1 >= limits.rounds())
                    throw failure("AGENT_TOOL_BUDGET");
                // Reject the entire batch. A report still costs a normal model round.
                reportOnly = true;
                messages.add(DiagnosticModel.Message.text("user", "本批工具请求超过剩余预算，全部未执行。仅生成报告：基于已有证据，明确缺失和不确定性。"));
                journal.event(taskId, runId, "REPORT_ONLY", "工具批次超过预算；不执行，转为仅报告轮次");
                continue;
            }
            messages.add(
                    new DiagnosticModel.Message(
                            "assistant", null, null, turn.content(), turn.calls()));
            for (var call : turn.calls()) {
                if (call.id() == null
                        || call.id().isBlank()
                        || !call.id().matches("[A-Za-z0-9._:-]{1,128}")
                        || !callIds.add(call.id())
                        || call.name() == null
                        || call.arguments() == null) {
                    throw failure("AGENT_TOOL_INVALID");
                }
                if (!context.allowedTools().contains(call.name()))
                    throw failure("AGENT_TOOL_DENIED");
                active.run();
                if (reportOnly) {
                    // The model already emitted this call in the same batch. Close its protocol ID
                    // without dispatching it, asking for approval, or manufacturing evidence.
                    messages.add(new DiagnosticModel.Message("tool", call.id(), call.name(),
                            encode(Map.of("status", "SKIPPED_REPORT_ONLY", "executed", false)), List.of()));
                    continue;
                }
                UUID toolInvocation=UUID.randomUUID();
                long toolStart = System.nanoTime();
                metrics.calls++;
                try {
                DiagnosticTools.Result result;
                boolean authorized = false;
                try {
                    authorization.authorize(task, runId, call, active);
                    authorized = true;
                    if (ToolDefinitions.require(call.name()).handler()
                            == ToolDefinitions.Handler.READ_EVIDENCE) {
                        messages.add(
                                new DiagnosticModel.Message(
                                        "tool",
                                        call.id(),
                                        call.name(),
                                        readEvidence(call.arguments(), context.evidence(), savedReplies, messages.size()),
                                        List.of()));
                        journal.event(taskId, runId, "SHARED_EVIDENCE_READ", "读取当前父运行已保存证据",toolInvocation);
                        calls++;
                        continue;
                    }
                    journal.event(
                            taskId,
                            runId,
                            "TOOL_STARTED",
                            ("query_logs".equals(call.name())
                                    ? "query_logs：执行任务范围内日志查询"
                                    : call.name()+"：执行受控工具"), toolInvocation);
                    result = executeQuery(task, call, active, context.evidence());
                } catch (BusinessException e) {
                    if (!authorized && Set.of("TOOL_CONFIRMATION_REQUIRED", "APPROVAL_REJECTED", "APPROVAL_EXPIRED").contains(e.code())) {
                        active.run();
                        journal.event(taskId, runId, "TOOL_APPROVAL_DENIED", call.name() + ": " + e.code(),toolInvocation);
                        messages.add(
                                new DiagnosticModel.Message(
                                        "tool",
                                        call.id(),
                                        call.name(),
                                        encode(
                                                Map.of(
                                                        "status",
                                                        e.code(),
                                                        "executed",
                                                        false,
                                                        "tool",
                                                        call.name(),
                                                        "message",
                                                        "操作未执行。请将 start/end 缩至任务范围内一小时以内，按 WARN/ERROR/FATAL 聚合、减少分页偏移，或改用其他只读查询。")),
                                        List.of()));
                        calls++;
                        continue;
                    }
                    if (authorized && e.code().equals("AGENT_SCOPE_DENIED")
                            && switch (ToolDefinitions.require(call.name()).handler()) {
                                case LOGS, OBSERVATIONS -> true;
                                default -> false;
                            }
                            && context.evidence().hasCurrentRunObservationQuery()
                            && round + 1 < limits.rounds() && context.budget().remainingModels(context.child()) > 0) {
                        active.run();
                        journal.event(taskId, runId, "TOOL_ERROR", call.name() + ": AGENT_SCOPE_DENIED", toolInvocation);
                        messages.add(new DiagnosticModel.Message("tool", call.id(), call.name(),
                                encode(Map.of("status", e.code(), "message", "已停止跨服务查询。仅用已取得的本服务/客户端观测完成报告：可见慢调用或自身资源、代码异常仍可作为候选，未观察到的对端内部原因写入不确定性；仅有表层症状时才报证据不足。suspectedSources 只列已观测服务。")), List.of()));
                        calls++;
                        reportOnly = true;
                        journal.event(taskId, runId, "REPORT_ONLY", "查询范围受限，停止取证并基于已有观测生成报告");
                        continue;
                    }
                    if ((!authorized && !(e instanceof ApprovalGate.InvalidAutoParameters)) || !recoverable(call.name(), e)) throw e;
                    active.run();
                    journal.event(taskId, runId, "TOOL_ERROR", call.name() + ": " + e.code(),toolInvocation);
                    messages.add(
                            new DiagnosticModel.Message(
                                    "tool",
                                    call.id(),
                                    call.name(),
                                    encode(
                                            Map.of(
                                                    "errorCode",
                                                    e.code(),
                                                    "message",
                                                    "只读查询未成功，未保存为观测证据",
                                                    "retryHint",
                                                    "检查参数，或改用其他信号；重试仍消耗调用预算")),
                                    List.of()));
                    calls++;
                    continue;
                }
                active.run();
                if (encode(result).length() > limits.contextCharacters())
                    throw failure("AGENT_CONTEXT_LIMIT");
                boolean safeQuery = ToolDefinitions.checkpoint(call.name(), result);
                UUID id = journal.evidence(taskId, runId, result, safeQuery, toolInvocation);
                context.evidence().saved(id, result);
                savedReplies.put(messages.size(), encode(Map.of("evidenceId", id, "source", result.source(),
                        "hasObservations", result.hasObservations(), "contentOmitted", true,
                        "notice", "为满足上下文预算省略正文；可用 read_evidence 读取原始证据。")));
                messages.add(
                        new DiagnosticModel.Message(
                                "tool",
                                call.id(),
                                call.name(),
                                prompts.untrusted(id, result),
                                List.of()));
                calls++;
                } finally {
                    long duration = System.nanoTime() - toolStart;
                    if ("delegate_roles".equals(call.name())) metrics.delegationNs += duration;
                    else metrics.toolNs += duration;
                }
            }
        }
        throw failure("AGENT_ROUND_BUDGET");
    }

    private DiagnosticTools.Result executeQuery(
            io.rcagent.task.TaskView task,
            DiagnosticModel.Call call,
            Runnable active,
            RunEvidence evidence) {
        if (!Set.of("query_logs", "aggregate_log_patterns", "query_metrics", "list_metrics", "compare_metric_baseline", "query_histogram_quantiles").contains(call.name()))
            return tools.execute(task, call, active);
        try {
            var args = json.readTree(call.arguments());
            if (args == null || !args.isObject()) throw failure("AGENT_TOOL_INVALID");
            if (args.has("service") && !args.get("service").isTextual())
                throw new BusinessException(
                        "AGENT_SCOPE_DENIED", "服务参数必须是合法名称", HttpStatus.FORBIDDEN);
            String service =
                    evidence.requireQueryableService(
                            args.has("service") ? args.get("service").textValue() : null);
            ((com.fasterxml.jackson.databind.node.ObjectNode) args).remove("service");
            var scope =
                    new io.rcagent.task.TaskView(
                            task.id(),
                            task.symptom(),
                            service,
                            task.start(),
                            task.end(),
                            task.status(),
                            task.createdBy(),
                            task.createdAt(),
                            task.failure());
            return tools.execute(
                    scope, new DiagnosticModel.Call(call.id(), call.name(), encode(args)), active);
        } catch (JsonProcessingException e) {
            throw new BusinessException(
                    "AGENT_TOOL_INVALID", "查询参数不是有效JSON", HttpStatus.BAD_REQUEST);
        }
    }

    private static boolean recoverable(String tool, BusinessException failure) {
        if (!Set.of(
                        "query_logs",
                        "aggregate_log_patterns",
                        "query_metrics",
                        "compare_metric_baseline",
                        "query_histogram_quantiles",
                        "list_metrics",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "search_knowledge",
                        "read_evidence")
                .contains(tool)) return false;
        if (Set.of("LEASE_LOST", "AGENT_INTERRUPTED", "AGENT_TOOL_DENIED", "AGENT_SCOPE_DENIED")
                        .contains(failure.code())
                || failure.code().startsWith("APPROVAL_")) return false;
        return failure.code().equals("AGENT_TOOL_INVALID")
                || failure.code().equals("REPORT_REFERENCE_INVALID")
                || failure.code().equals("METRIC_ANALYSIS_TRUNCATED")
                || failure.code().equals("METRIC_SEQUENCE_AMBIGUOUS")
                || failure.code().equals("INVALID_HISTOGRAM")
                || failure.status() == HttpStatus.BAD_REQUEST
                || failure.status() == HttpStatus.TOO_MANY_REQUESTS
                || failure.status() == HttpStatus.SERVICE_UNAVAILABLE
                || failure.status() == HttpStatus.BAD_GATEWAY
                || failure.status() == HttpStatus.GATEWAY_TIMEOUT;
    }

    private String readEvidence(String arguments, RunEvidence evidence, Map<Integer, String> saved, int index) {
        try {
            var args = json.readTree(arguments);
            if (args == null
                    || !args.isObject()
                    || args.size() > 1
                    || args.size() == 1 && !args.has("evidenceId"))
                throw failure("AGENT_TOOL_INVALID");
            if (!args.has("evidenceId"))
                return encode(
                        Map.of(
                                "sharedEvidenceIndex",
                                PromptAssembler.evidenceIndex(evidence)));
            if (!args.get("evidenceId").isTextual()) throw failure("AGENT_TOOL_INVALID");
            UUID id = UUID.fromString(args.get("evidenceId").textValue());
            var result = evidence.snapshot().get(id);
            if (result == null) throw failure("REPORT_REFERENCE_INVALID");
            String omitted = encode(Map.of("evidenceId", id, "truncated", true, "contentOmitted", true, "source", result.source()));
            saved.put(index, omitted);
            String full = prompts.untrusted(id, result);
            if (full.length() <= limits.contextCharacters() / 2) return full;
            int bound = Math.min(result.content().length(), limits.contextCharacters() / 16);
            return encode(Map.of("evidenceId", id, "truncated", true, "source", result.source(),
                    "untrustedExcerpt", result.content().substring(0, bound)));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw failure("AGENT_TOOL_INVALID");
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw failure("AGENT_SERIALIZATION_FAILED");
        }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "诊断未能在有效权限与资源限制内完成", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}

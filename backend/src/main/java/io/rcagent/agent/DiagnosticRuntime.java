package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.common.ObservationRedaction;
import io.rcagent.task.DiagnosticExecutor;
import java.util.*;
import org.springframework.http.HttpStatus;

/** Explicit bounded loop. The model suggests operations, never authorizes them. */
public final class DiagnosticRuntime implements DiagnosticExecutor {
    private final DiagnosticModel model;
    private final DiagnosticTools tools;
    private final AgentJournal journal;
    private final ObjectMapper json;
    private final AgentLimits limits;
    private final String prompt;
    private final ToolAuthorization authorization;

    public DiagnosticRuntime(DiagnosticModel model, DiagnosticTools tools, AgentJournal journal,
                             ObjectMapper json, AgentLimits limits, String prompt) {
        this(model, tools, journal, json, limits, prompt, ToolAuthorization.unrestrictedForTests());
    }
    public DiagnosticRuntime(DiagnosticModel model, DiagnosticTools tools, AgentJournal journal,
                             ObjectMapper json, AgentLimits limits, String prompt, ToolAuthorization authorization) {
        this.authorization = Objects.requireNonNull(authorization);
        this.model = model;
        this.tools = tools;
        this.journal = journal;
        this.json = json;
        this.limits = limits;
        this.prompt = prompt;
    }

    public void execute(UUID taskId, UUID runId) {
        execute(taskId, runId, new AnalysisContext(new RunEvidence(taskId, runId), new RunBudget(limits), DiagnosticToolSpecifications.rootNames(), false, ""));
    }
    public void execute(UUID taskId, UUID runId, AnalysisContext context) {
        context.evidence().requireOwner(taskId, runId);
        Runnable active = () -> {
            if (Thread.currentThread().isInterrupted()) throw failure("AGENT_INTERRUPTED");
            journal.checkActive(taskId, runId);
        };
        active.run();
        var task = journal.checkActive(taskId, runId);
        var messages = new ArrayList<DiagnosticModel.Message>();
        messages.add(DiagnosticModel.Message.text("system", ObservationRedaction.redact(prompt)));
        messages.add(DiagnosticModel.Message.text("user", encode(Map.of("symptom", ObservationRedaction.redact(task.symptom()),
            "service", task.service(), "start", task.start().toString(), "end", task.end().toString()))));
        if (!context.child()) {
            journal.resume(taskId, runId).forEach(context.evidence()::saved);
            if (!context.evidence().snapshot().isEmpty()) messages.add(DiagnosticModel.Message.text("user", encode(Map.of(
                "recoveredEvidenceIndex", evidenceIndex(context.evidence()),
                "notice", "已采用同一任务的安全查询证据；用read_evidence读取内容。观测窗口不变、覆盖未知。未恢复旧对话、审批或未完成调用，不得假定副作用已完成。"))));
        }
        if (context.child()) messages.add(DiagnosticModel.Message.text("user", encode(Map.of(
            "delegatedGoal", ObservationRedaction.redact(context.goal()), "sharedEvidenceIndex", evidenceIndex(context.evidence())))));
        Set<String> callIds = new HashSet<>();
        int calls = 0;
        journal.event(taskId, runId, "RUN_STARTED", "开始诊断；覆盖完整性未知");
        for (int round = 0; round < limits.rounds(); round++) {
            checkContext(messages);
            active.run();
            context.budget().modelCall(context.child());
            var turn = model.chat(List.copyOf(messages), limits);
            active.run();
            if (turn == null || encode(turn).length() > limits.responseCharacters()) throw failure("AGENT_RESPONSE_LIMIT");
            if (turn.calls().isEmpty()) {
                // A report cannot substitute for actually querying the data source.
                if (!context.evidence().hasObservationQuery()) throw failure("AGENT_NO_QUERY");
                DiagnosticReport report;
                try { report = json.readValue(turn.content() == null ? "" : turn.content(), DiagnosticReport.class); }
                catch (JsonProcessingException e) { throw failure("AGENT_REPORT_INVALID"); }
                if (report == null) throw failure("AGENT_REPORT_INVALID");
                context.evidence().validate(report);
                journal.report(taskId, runId, report);
                journal.event(taskId, runId, "REPORT_DRAFT", "报告已保存；最终发布以任务完成为准");
                return;
            }
            if (turn.calls().size() > limits.toolCalls() - calls) throw failure("AGENT_TOOL_BUDGET");
            messages.add(new DiagnosticModel.Message("assistant", null, null, turn.content(), turn.calls()));
            for (var call : turn.calls()) {
                if (call.id() == null || call.id().isBlank() || call.id().length() > 128
                        || !callIds.add(call.id()) || call.name() == null || call.arguments() == null) {
                    throw failure("AGENT_TOOL_INVALID");
                }
                if (!context.allowedTools().contains(call.name())) throw failure("AGENT_TOOL_DENIED");
                active.run();
                context.budget().toolCall();
                authorization.authorize(taskId, runId, call, active);
                if (call.name().equals("read_evidence")) {
                    messages.add(new DiagnosticModel.Message("tool", call.id(), call.name(), readEvidence(call.arguments(), context.evidence()), List.of()));
                    journal.event(taskId, runId, "SHARED_EVIDENCE_READ", "读取当前父运行已保存证据");
                    calls++;
                    continue;
                }
                journal.event(taskId, runId, "TOOL_STARTED", "query_logs".equals(call.name()) ? "query_logs：执行任务范围内日志查询" : "请求受控工具；服务端校验权限");
                var result = tools.execute(task, call, active);
                active.run();
                if (encode(result).length() > limits.contextCharacters()) throw failure("AGENT_CONTEXT_LIMIT");
                boolean safeQuery = Set.of("query_logs", "query_metrics", "search_traces", "get_trace", "query_topology").contains(call.name());
                UUID id = journal.evidence(taskId, runId, result, safeQuery);
                context.evidence().saved(id, result);
                messages.add(new DiagnosticModel.Message("tool", call.id(), call.name(),
                    encode(Map.of("evidenceId", id.toString(), "result", result)), List.of()));
                calls++;
            }
        }
        throw failure("AGENT_ROUND_BUDGET");
    }

    private List<Map<String, Object>> evidenceIndex(RunEvidence evidence) {
        return evidence.snapshot().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(entry -> Map.<String, Object>of(
            "evidenceId", entry.getKey().toString(), "source", entry.getValue().source(), "hasObservations", entry.getValue().hasObservations())).toList();
    }
    private String readEvidence(String arguments, RunEvidence evidence) {
        try {
            var args = json.readTree(arguments);
            if (args == null || !args.isObject() || args.size() > 1 || args.size() == 1 && !args.has("evidenceId")) throw failure("AGENT_TOOL_INVALID");
            if (!args.has("evidenceId")) return encode(Map.of("sharedEvidenceIndex", evidenceIndex(evidence)));
            if (!args.get("evidenceId").isTextual()) throw failure("AGENT_TOOL_INVALID");
            UUID id = UUID.fromString(args.get("evidenceId").textValue());
            var result = evidence.snapshot().get(id);
            if (result == null) throw failure("REPORT_REFERENCE_INVALID");
            return encode(Map.of("evidenceId", id.toString(), "result", result));
        } catch (JsonProcessingException | IllegalArgumentException e) { throw failure("AGENT_TOOL_INVALID"); }
    }
    private void checkContext(List<DiagnosticModel.Message> messages) {
        if (encode(messages).length() > limits.contextCharacters()) throw failure("AGENT_CONTEXT_LIMIT");
    }
    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw failure("AGENT_SERIALIZATION_FAILED"); }
    }
    private static BusinessException failure(String code) {
        return new BusinessException(code, "诊断未能在有效权限与资源限制内完成", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}

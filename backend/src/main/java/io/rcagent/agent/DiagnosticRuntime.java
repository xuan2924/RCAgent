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

    public DiagnosticRuntime(DiagnosticModel model, DiagnosticTools tools, AgentJournal journal,
                             ObjectMapper json, AgentLimits limits, String prompt) {
        this.model = model;
        this.tools = tools;
        this.journal = journal;
        this.json = json;
        this.limits = limits;
        this.prompt = prompt;
    }

    public void execute(UUID taskId, UUID runId) {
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
        Map<UUID, Boolean> evidence = new HashMap<>();
        Set<String> services = new HashSet<>();
        Map<UUID, Set<String>> evidenceTraces = new HashMap<>();
        Set<String> callIds = new HashSet<>();
        int calls = 0;
        journal.event(taskId, runId, "RUN_STARTED", "开始诊断；覆盖完整性未知");
        for (int round = 0; round < limits.rounds(); round++) {
            checkContext(messages);
            active.run();
            var turn = model.chat(List.copyOf(messages), limits);
            active.run();
            if (turn == null || encode(turn).length() > limits.responseCharacters()) throw failure("AGENT_RESPONSE_LIMIT");
            if (turn.calls().isEmpty()) {
                // A report cannot substitute for actually querying the data source.
                if (evidence.isEmpty()) throw failure("AGENT_NO_QUERY");
                DiagnosticReport report;
                try { report = json.readValue(turn.content() == null ? "" : turn.content(), DiagnosticReport.class); }
                catch (JsonProcessingException e) { throw failure("AGENT_REPORT_INVALID"); }
                if (report == null) throw failure("AGENT_REPORT_INVALID");
                report.validate(evidence, services, evidenceTraces);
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
                active.run();
                journal.event(taskId, runId, "TOOL_STARTED", "query_logs".equals(call.name()) ? "query_logs：执行任务范围内日志查询" : "请求受控工具；服务端校验权限");
                var result = tools.execute(task, call, active);
                active.run();
                if (encode(result).length() > limits.contextCharacters()) throw failure("AGENT_CONTEXT_LIMIT");
                UUID id = journal.evidence(taskId, runId, result);
                evidence.put(id, result.hasObservations());
                services.addAll(result.services());
                evidenceTraces.put(id, result.traceIds());
                messages.add(new DiagnosticModel.Message("tool", call.id(), call.name(),
                    encode(Map.of("evidenceId", id.toString(), "result", result)), List.of()));
                calls++;
            }
        }
        throw failure("AGENT_ROUND_BUDGET");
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

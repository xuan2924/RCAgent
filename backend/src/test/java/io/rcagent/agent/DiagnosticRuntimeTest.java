package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.model.ModelCaps;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.ToolDefinitions;
import io.rcagent.agent.tools.ToolPolicy;
import io.rcagent.agent.tools.ToolAuthorization;
import io.rcagent.agent.tools.ReadOnlyGuardrail;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.*;

class DiagnosticRuntimeTest {
    private final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    private final ObjectMapper json = new ObjectMapper();
    private final Journal journal = new Journal();
    private final DiagnosticModel.Call query =
            new DiagnosticModel.Call("call1", "query_logs", "{}");

    private DiagnosticTools tools() {
        return (scope, call, control) ->
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS", "connection wait timeout", true, Set.of("orders"));
    }

    private DiagnosticReport report(UUID id) {
        return new DiagnosticReport(
                DiagnosticReport.Verdict.CANDIDATES,
                "需要进一步检查",
                List.of("orders"),
                List.of(new DiagnosticReport.Hypothesis("连接压力", List.of(id))),
                List.of(new DiagnosticReport.Observation("连接等待超时", List.of(id))),
                List.of("覆盖未知"),
                List.of("相关不是因果"),
                List.of(
                        new DiagnosticReport.Recommendation(
                                "检查配置",
                                "避免直接重启",
                                "配置",
                                List.of("核对配置"),
                                List.of(),
                                List.of("只读权限"),
                                "无变更，无需回滚")));
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private com.fasterxml.jackson.databind.JsonNode parse(String value) {
        try {
            return json.readTree(value);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private DiagnosticModel.Call reportCall(UUID id) {
        return reportCall(report(id));
    }

    private final java.util.concurrent.atomic.AtomicInteger reportCalls =
            new java.util.concurrent.atomic.AtomicInteger();

    private DiagnosticModel.Call reportCall(DiagnosticReport report) {
        try {
            return new DiagnosticModel.Call(
                    "report_" + reportCalls.incrementAndGet(),
                    "submit_report",
                    json.writeValueAsString(report));
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private DiagnosticRuntime runtime(
            DiagnosticModel model, DiagnosticTools tools, AgentLimits limits, ToolAuthorization authorization) {
        return new DiagnosticRuntime(model, tools, journal, json, limits, "diagnose", authorization);
    }

    @Test
    void queriesThenSubmitsReportReferencingOnlyCurrentRunEvidence() {
        DiagnosticModel model =
                (context, limits) -> {
                    if (journal.evidenceId == null)
                        return new DiagnosticModel.Turn(null, List.of(query));
                    assertThat(context.getLast().content()).contains(journal.evidenceId.toString());
                    return new DiagnosticModel.Turn(null, List.of(reportCall(journal.evidenceId)));
                };
        runtime(model, tools(), AgentLimits.defaults(), TestAuthorization.ALLOW).execute(task, run);
        assertThat(journal.saved).isNotNull();
        assertThat(journal.events).contains("TOOL_STARTED", "REPORT_DRAFT");
    }

    @Test
    void repeatedReadsFoldOlderSavedCopiesWithoutLosingToolIds() {
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            int n = rounds.incrementAndGet();
            if (n == 1) return new DiagnosticModel.Turn(null, List.of(query));
            if (n < 5) return new DiagnosticModel.Turn(null, List.of(new DiagnosticModel.Call("read"+n, "read_evidence", "{\"evidenceId\":\""+journal.evidenceId+"\"}")));
            var reads = messages.stream().filter(m -> m.role().equals("tool") && m.name().equals("read_evidence")).toList();
            assertThat(reads).extracting(DiagnosticModel.Message::callId).containsExactly("read2", "read3", "read4");
            assertThat(reads.getFirst().content()).contains("contentOmitted");
            assertThat(reads.getLast().content()).contains("UNTRUSTED_DATA");
            return new DiagnosticModel.Turn(null, List.of(reportCall(journal.evidenceId)));
        };
        runtime(model, (s,c,a) -> new DiagnosticTools.Result("CLICKHOUSE_LOGS", "x".repeat(1800), true, Set.of("orders")), new AgentLimits(6, 6, 5000, 2000), TestAuthorization.ALLOW).execute(task, run);
        assertThat(journal.saved).isNotNull();
    }

    @Test
    void invalidReportSubmissionGetsStructuredFeedbackAndCanBeCorrected() {
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            int round = rounds.incrementAndGet();
            if (round == 1) return new DiagnosticModel.Turn(null, List.of(query));
            if (round == 2) return new DiagnosticModel.Turn(null, List.of(reportCall(UUID.randomUUID())));
            assertThat(messages.getLast().content()).contains("REPORT_REJECTED", "REPORT_REFERENCE_INVALID");
            return new DiagnosticModel.Turn(null, List.of(reportCall(journal.evidenceId)));
        };
        runtime(model, tools(), AgentLimits.defaults(), TestAuthorization.ALLOW).execute(task, run);
        assertThat(journal.events).containsSubsequence("REPORT_REPAIR_REQUESTED", "REPORT_DRAFT", "RUN_METRICS");
        assertThat(journal.saved.causes().getFirst().evidenceIds()).containsExactly(journal.evidenceId);
    }

    @Test
    void cumulativeToolResultsFitByReferencingOlderSavedEvidence() {
        var limits = new AgentLimits(4, 5, 5000, 2000);
        String payload = "observed".repeat(400);
        var second = new DiagnosticModel.Call("call2", "query_logs", "{}");
        DiagnosticModel model = (messages, budget) -> {
            if (journal.evidenceWrites == 0) return new DiagnosticModel.Turn(null, List.of(query, second));
            assertThat(encode(messages).length()).isLessThanOrEqualTo(budget.contextCharacters());
            var replies = messages.stream().filter(m -> m.role().equals("tool")).toList();
            assertThat(replies).extracting(DiagnosticModel.Message::callId).containsExactly("call1", "call2");
            var older = parse(replies.getFirst().content());
            var id = UUID.fromString(older.get("evidenceId").asText());
            assertThat(older.get("contentOmitted").asBoolean()).isTrue();
            assertThat(journal.results.get(id).content()).isEqualTo(payload);
            assertThat(replies.getLast().content()).contains(payload, "UNTRUSTED_DATA");
            return new DiagnosticModel.Turn(null, List.of(reportCall(id)));
        };
        runtime(model, (scope, call, active) -> new DiagnosticTools.Result(
                "CLICKHOUSE_LOGS", payload, true, Set.of("orders")), limits, TestAuthorization.ALLOW).execute(task, run);
        assertThat(journal.saved).isNotNull();
    }

    @Test
    void pairedContextBudgetsMeasureTheSameTwoToolReplies() {
        String payload = "observed".repeat(400);
        var lengths = new ArrayList<Integer>();
        for (int cap : List.of(16000, 5000)) {
            var session = new Journal();
            DiagnosticModel model = (messages, limits) -> {
                if (session.evidenceWrites == 0) return new DiagnosticModel.Turn(null, List.of(query,
                        new DiagnosticModel.Call("call2", "query_logs", "{}")));
                var replies = messages.stream().filter(m -> m.role().equals("tool")).toList();
                assertThat(replies).extracting(DiagnosticModel.Message::callId).containsExactly("call1", "call2");
                var first = parse(replies.getFirst().content());
                UUID id = UUID.fromString(first.get("evidenceId").asText());
                assertThat(session.results.get(id).content()).isEqualTo(payload);
                assertThat(first.path("contentOmitted").asBoolean()).isEqualTo(cap == 5000);
                int length = encode(messages).length();
                assertThat(length).isLessThanOrEqualTo(cap);
                lengths.add(length);
                return new DiagnosticModel.Turn(
                        null,
                        List.of(
                                new DiagnosticModel.Call(
                                        "report_" + cap,
                                        "submit_report",
                                        reportArgs(session, id))));
            };
            new DiagnosticRuntime(model, (scope, call, active) -> new DiagnosticTools.Result(
                    "CLICKHOUSE_LOGS", payload, true, Set.of("orders")), session, json,
                    new AgentLimits(4, 5, cap, 2000), "diagnose", TestAuthorization.ALLOW).execute(task, run);
            assertThat(session.saved).isNotNull();
        }
        assertThat(lengths).hasSize(2);
        assertThat(lengths.get(1)).isLessThan(lengths.get(0));
        System.out.printf("context_pair full_chars=%d folded_chars=%d%n", lengths.get(0), lengths.get(1));
    }

    private static String reportArgs(Journal session, UUID id) {
        try {
            return new ObjectMapper().writeValueAsString(
                    new DiagnosticReport(
                            DiagnosticReport.Verdict.CANDIDATES,
                            "需要进一步检查",
                            List.of("orders"),
                            List.of(new DiagnosticReport.Hypothesis("连接压力", List.of(id))),
                            List.of(),
                            List.of("覆盖未知"),
                            List.of(),
                            List.of()));
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void modelChoosesMultipleSignalsAndCanCiteBoth() {
        String trace = "0123456789abcdef0123456789abcdef";
        DiagnosticModel model =
                (context, limits) -> {
                    var results =
                            context.stream()
                                    .filter(message -> message.role().equals("tool"))
                                    .toList();
                    if (results.isEmpty())
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        new DiagnosticModel.Call(
                                                "metrics",
                                                "query_metrics",
                                                "{\"name\":\"pool.wait\",\"kind\":\"GAUGE\"}"),
                                        new DiagnosticModel.Call(
                                                "trace",
                                                "get_trace",
                                                "{\"traceId\":\"" + trace + "\"}")));
                    var ids =
                            results.stream()
                                    .map(
                                            message -> {
                                                try {
                                                    return UUID.fromString(
                                                            json.readTree(message.content())
                                                                    .get("evidenceId")
                                                                    .asText());
                                                } catch (java.io.IOException e) {
                                                    throw new AssertionError(e);
                                                }
                                            })
                                    .toList();
                    var report =
                            new DiagnosticReport(
                                    DiagnosticReport.Verdict.CANDIDATES,
                                    "指标与链路显示相关压力",
                                    List.of("orders"),
                                    List.of(new DiagnosticReport.Hypothesis("候选压力源", ids)),
                                    List.of(),
                                    List.of("采样覆盖未知"),
                                    List.of("相关不等于因果"),
                                    List.of(),
                                    List.of(new DiagnosticReport.SuspectedSource("orders", ids)),
                                    List.of(new DiagnosticReport.RelatedTrace(trace, List.of(ids.get(1)))));
                    return new DiagnosticModel.Turn(null, List.of(reportCall(report)));
                };
        runtime(
                        model,
                        (scope, call, control) ->
                                new DiagnosticTools.Result(
                                        call.name().equals("get_trace")
                                                ? "CLICKHOUSE_GET_TRACE"
                                                : "CLICKHOUSE_QUERY_METRICS",
                                        "observations",
                                        true,
                                        Set.of("orders"),
                                        call.name().equals("get_trace") ? Set.of(trace) : Set.of()),
                        AgentLimits.defaults(),
                        TestAuthorization.ALLOW)
                .execute(task, run);
        assertThat(journal.evidenceWrites).isEqualTo(2);
        assertThat(journal.saved.causes().getFirst().evidenceIds()).hasSize(2);
        assertThat(journal.saved.relatedTraces().getFirst().traceId()).isEqualTo(trace);
    }

    @Test
    void oversizedBatchIsNotExecutedAndRemainingRoundCanProduceValidatedReport() {
        var turns = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (context, limits) -> {
            switch (turns.incrementAndGet()) {
                case 1: return new DiagnosticModel.Turn(null, List.of(query));
                case 2: return new DiagnosticModel.Turn(null, List.of(
                        new DiagnosticModel.Call("a", "query_logs", "{}"),
                        new DiagnosticModel.Call("b", "query_logs", "{}")));
                default:
                    assertThat(context.getLast().content()).contains("仅生成报告");
                    return new DiagnosticModel.Turn(null, List.of(reportCall(journal.evidenceId)));
            }
        };
        runtime(model, tools(), new AgentLimits(3, 2, 60000, 16000), TestAuthorization.ALLOW).execute(task, run);
        assertThat(journal.evidenceWrites).isEqualTo(1);
        assertThat(journal.saved).isNotNull();
    }

    @Test
    void repeatedToolsCannotExceedBudget() {
        DiagnosticModel model = (context, limits) -> new DiagnosticModel.Turn(null, List.of(query));
        assertThatThrownBy(
                        () ->
                                runtime(model, tools(), new AgentLimits(8, 1, 60000, 16000), TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_TOOL_BUDGET");
        assertThat(journal.evidenceWrites).isEqualTo(1);
        assertThat(journal.saved).isNull();
    }

    @Test
    void authorizationFailurePreventsQueryAndRuntimeLocalToolExecution() {
        ToolAuthorization interrupted =
                (task, run, call, active) -> {
                    throw new BusinessException(
                            "AGENT_INTERRUPTED", "interrupted", HttpStatus.CONFLICT);
                };
        for (String tool : List.of("query_logs", "read_evidence")) {
            assertThatThrownBy(
                            () ->
                                    runtime(
                                                    (context, limits) ->
                                                            new DiagnosticModel.Turn(
                                                                    null,
                                                                    List.of(new DiagnosticModel.Call("1", tool, "{}"))),
                                                    (scope, call, control) -> {
                                                        throw new AssertionError("Unauthorized operation must not execute");
                                                    },
                                                    AgentLimits.defaults(),
                                                    interrupted)
                                            .execute(task, run))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo("AGENT_INTERRUPTED");
        }
        assertThat(journal.evidenceWrites).isZero();
        assertThat(journal.saved).isNull();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"window", "offset", "severity"})
    void readOnlyGuardrailRejectionExecutesNothingWritesNothingAndFeedsBackStructuredResult(
            String rule) {
        journal.windowEnd = Instant.parse("2026-01-01T02:00:00Z");
        String tool = rule.equals("severity") ? "aggregate_log_patterns" : "query_logs";
        String arguments =
                switch (rule) {
                    case "offset" -> "{\"offset\":2000}";
                    case "severity" -> "{\"severity\":\"INFO\"}";
                    default -> "{}";
                };
        var executed = java.util.Collections.synchronizedList(new ArrayList<String>());
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    int n = rounds.getAndIncrement();
                    if (n == 0)
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(new DiagnosticModel.Call("bad_risky", tool, arguments)));
                    if (n == 1) {
                        assertThat(messages.getLast().content())
                                .contains("\"status\":\"TOOL_GUARDRAIL_DENIED\"", "\"executed\":false",
                                        "\"tool\":\"" + tool + "\"", "一小时以内");
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        new DiagnosticModel.Call(
                                                "safe_alt", "query_logs", "{\"end\":\"2026-01-01T01:00:00Z\"}")));
                    }
                    UUID id = journal.evidenceId;
                    var normal =
                            new DiagnosticReport(
                                    DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED,
                                    "窗口正常",
                                    List.of("orders"),
                                    List.of(),
                                    List.of(new DiagnosticReport.Observation("无报错", List.of(id))),
                                    List.of(),
                                    List.of("高风险查询被拒绝"),
                                    List.of());
                    return new DiagnosticModel.Turn(null, List.of(reportCall(normal)));
                };
        DiagnosticTools tools =
                (scope, call, active) -> {
                    if ("bad_risky".equals(call.id()))
                        throw new AssertionError("Rejected tool must never execute");
                    executed.add(call.id());
                    return new DiagnosticTools.Result(
                            "CLICKHOUSE_LOGS", "{\"rows\":[{\"msg\":\"ok\"}]}", true, Set.of("orders"));
                };
        runtime(model, tools, AgentLimits.defaults(), new ReadOnlyGuardrail(ToolPolicy.defaults()))
                .execute(task, run);
        assertThat(executed).containsExactly("safe_alt");
        assertThat(journal.events)
                .contains("REPORT_DRAFT")
                .doesNotContain("TOOL_GUARDRAIL_DENIED", "TOOL_ERROR");
        assertThat(journal.events.stream().filter("TOOL_STARTED"::equals).count()).isEqualTo(1);
        assertThat(journal.summaries).doesNotContainKey("TOOL_GUARDRAIL_DENIED");
        assertThat(journal.evidenceWrites).isEqualTo(1);
        assertThat(journal.saved.verdict()).isEqualTo(DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED);
    }

    @Test
    void guardrailDenialAloneWritesNoEventOrEvidence() {
        journal.windowEnd = Instant.parse("2026-01-01T02:00:00Z");
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) ->
                        new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        new DiagnosticModel.Call(
                                                "bad-" + round.incrementAndGet(), "query_logs", "{}")));
        DiagnosticTools neverExecutes =
                (scope, call, active) -> {
                    throw new AssertionError("Guardrail-denied call must never execute");
                };
        assertThatThrownBy(
                        () ->
                                runtime(
                                                model,
                                                neverExecutes,
                                                AgentLimits.defaults(),
                                                new ReadOnlyGuardrail(ToolPolicy.defaults()))
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_ROUND_BUDGET");
        assertThat(journal.events)
                .doesNotContain(
                        "TOOL_GUARDRAIL_DENIED", "TOOL_ERROR", "TOOL_STARTED", "EVIDENCE_SAVED");
        assertThat(journal.evidenceWrites).isZero();
        assertThat(journal.saved).isNull();
    }

    @Test
    void cancellationAfterModelPreventsToolDispatch() {
        DiagnosticModel model =
                (context, limits) -> {
                    assertThat(journal.roundState).isEqualTo("STARTED");
                    journal.cancelled = true;
                    return new DiagnosticModel.Turn(null, List.of(query),new DiagnosticModel.Usage(2,3,5,"STOP"));
                };
        assertThatThrownBy(
                        () ->
                                runtime(model, (scope, call, control) -> {
                                    throw new AssertionError("Cancelled tool must not run");
                                }, AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class);
        assertThat(journal.evidenceWrites).isZero();
        assertThat(journal.roundState).isEqualTo("COMPLETED");
        assertThat(journal.lastUsage.totalTokens()).isEqualTo(5);
    }

    @Test
    void contextAndResponseBudgetsFailWithoutPublishing() {
        DiagnosticModel unused = (context, limits) -> { throw new AssertionError("Context must be checked before model call"); };
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                unused,
                                                tools(),
                                                journal,
                                                json,
                                                new AgentLimits(2, 2, 1000, 1000),
                                                "x".repeat(1001),
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("AGENT_CONTEXT_LIMIT");
        DiagnosticModel large = (context, limits) -> new DiagnosticModel.Turn("x".repeat(1001), List.of());
        assertThatThrownBy(
                        () ->
                                runtime(large, tools(), new AgentLimits(2, 2, 10000, 1000), TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("AGENT_RESPONSE_LIMIT");
        assertThat(journal.saved).isNull();
    }

    @Test
    void roundBudgetDoesNotSilentlyProduceAnInsufficientReport() {
        assertThatThrownBy(
                        () ->
                                runtime((context, limits) -> new DiagnosticModel.Turn(null, List.of(query)),
                                        tools(), new AgentLimits(1, 2, 60000, 16000), TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("AGENT_ROUND_BUDGET");
        assertThat(journal.saved).isNull();
    }

    @Test
    void otherRunReferenceIsRejectedBeforeSavingReport() {
        DiagnosticModel model =
                (context, limits) -> {
                    if (journal.evidenceId == null)
                        return new DiagnosticModel.Turn(null, List.of(query));
                    return new DiagnosticModel.Turn(null, List.of(reportCall(UUID.randomUUID())));
                };
        assertThatThrownBy(
                        () ->
                                runtime(model, tools(), AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("REPORT_REFERENCE_INVALID");
        assertThat(journal.saved).isNull();
    }

    @Test
    void insufficientEvidenceMayCiteKnowledgeWhileNoAnomalyStillNeedsAnObservation() {
        var memory = new RunEvidence(task, run);
        var context =
                new AnalysisContext(
                        memory, new RunBudget(AgentLimits.defaults()), ToolDefinitions.rootNames());
        var turn = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    if (turn.getAndIncrement() == 0)
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(query, new DiagnosticModel.Call("knowledge", "search_knowledge", "{\"query\":\"timeout\"}")));
                    UUID reference =
                            memory.snapshot().entrySet().stream()
                                    .filter(entry -> entry.getValue().source().equals("KNOWLEDGE"))
                                    .findFirst().orElseThrow().getKey();
                    var report =
                            new DiagnosticReport(
                                    DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                                    "观测不足",
                                    List.of(),
                                    List.of(),
                                    List.of(new DiagnosticReport.Observation("历史案例仅供参考", List.of(reference))),
                                    List.of("日志为空"),
                                    List.of(),
                                    List.of());
                    return new DiagnosticModel.Turn(null, List.of(reportCall(report)));
                };
        runtime(
                        model,
                        (scope, call, active) ->
                                new DiagnosticTools.Result(
                                        call.name().equals("search_knowledge") ? "KNOWLEDGE" : "CLICKHOUSE_LOGS",
                                        "empty or historical",
                                        false,
                                        Set.of()),
                        AgentLimits.defaults(),
                        TestAuthorization.ALLOW)
                .execute(task, run, context);
        assertThat(journal.saved).isNotNull();
        assertThat(journal.saved.verdict()).isEqualTo(DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE);
        assertThat(journal.saved.observations().getFirst().evidenceIds())
                .allSatisfy(
                        id ->
                                assertThat(memory.snapshot().get(id).source())
                                        .isEqualTo("KNOWLEDGE"));
        UUID emptyQuery =
                memory.snapshot().entrySet().stream()
                        .filter(entry -> entry.getValue().source().equals("CLICKHOUSE_LOGS"))
                        .findFirst().orElseThrow().getKey();
        assertThatCode(
                        () ->
                                memory.validate(
                                        new DiagnosticReport(
                                                DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                                                "没有日志",
                                                List.of(),
                                                List.of(),
                                                List.of(new DiagnosticReport.Observation("查询返回空日志", List.of(emptyQuery))),
                                                List.of("覆盖未知"),
                                                List.of(),
                                                List.of())))
                .doesNotThrowAnyException();
        assertThatThrownBy(
                        () ->
                                memory.validate(
                                        new DiagnosticReport(
                                                DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED,
                                                "历史手册未提及异常",
                                                List.of(),
                                                List.of(),
                                                List.of(
                                                        new DiagnosticReport.Observation(
                                                                "历史参考",
                                                                List.of(
                                                                        memory.snapshot().entrySet()
                                                                                .stream()
                                                                                .filter(
                                                                                        entry ->
                                                                                                entry.getValue()
                                                                                                        .source()
                                                                                                        .equals(
                                                                                                                "KNOWLEDGE"))
                                                                                .findFirst()
                                                                                .orElseThrow()
                                                                                .getKey()))),
                                                List.of(),
                                                List.of(),
                                                List.of())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure ->
                                assertThat(failure.code())
                                        .isIn(
                                                "REPORT_SUPPORT_MISSING",
                                                "REPORT_OBSERVATION_REFERENCE_INVALID"));
    }

    @Test
    void knowledgeReferencesCannotReplaceAnActualObservationQuery() {
        var step = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) ->
                        step.getAndIncrement() == 0
                                ? new DiagnosticModel.Turn(
                                        null, List.of(new DiagnosticModel.Call("knowledge", "search_knowledge", "{\"query\":\"timeout\"}")))
                                : new DiagnosticModel.Turn(null, List.of(reportCall(UUID.randomUUID())));
        assertThatThrownBy(
                        () ->
                                runtime(
                                                model,
                                                (scope, call, active) ->
                                                        new DiagnosticTools.Result("KNOWLEDGE", "historical reference", false, Set.of()),
                                                AgentLimits.defaults(),
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("AGENT_NO_QUERY");
        assertThat(journal.saved).isNull();
    }

    @Test
    void knowledgeOnlyRunCannotSubmitNoAnomalyObserved() {
        var memory = new RunEvidence(task, run);
        var context = new AnalysisContext(memory, new RunBudget(AgentLimits.defaults()), ToolDefinitions.rootNames());
        var step = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    if (step.getAndIncrement() == 0)
                        return new DiagnosticModel.Turn(
                                null, List.of(new DiagnosticModel.Call("knowledge", "search_knowledge", "{\"query\":\"timeout\"}")));
                    UUID reference = memory.snapshot().entrySet().stream()
                            .filter(entry -> entry.getValue().source().equals("KNOWLEDGE"))
                            .findFirst().orElseThrow().getKey();
                    var report = new DiagnosticReport(DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED,
                            "历史手册未提及异常", List.of(), List.of(),
                            List.of(new DiagnosticReport.Observation("历史参考", List.of(reference))),
                            List.of(), List.of(), List.of());
                    return new DiagnosticModel.Turn(null, List.of(reportCall(report)));
                };
        assertThatThrownBy(
                        () ->
                                runtime(model,
                                                (scope, call, active) -> new DiagnosticTools.Result(
                                                        "KNOWLEDGE", "historical reference", false, Set.of()),
                                                AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run, context))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("AGENT_NO_QUERY");
        assertThat(journal.saved).isNull();
    }

    @Test
    void modelCannotFinishWithPlainTextInsteadOfTheReportTool() {
        assertThatThrownBy(
                        () ->
                                runtime((context, limits) -> new DiagnosticModel.Turn("{}", List.of()),
                                        tools(), AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("AGENT_REPORT_INVALID");
    }

    @Test
    void linkedAlertsAreBoundedUntrustedHintsAndDoNotCountAsObservations() {
        journal.alerts = List.of(new AgentJournal.AlertContext(
                "event", "alert", "prometheus", "start", "received", "ErrorLogRateHigh", "FIRING", "password=sensitive", 3));
        DiagnosticModel model = (messages, limits) -> {
            assertThat(messages).anySatisfy(message -> assertThat(message.content())
                    .contains("untrustedAlertContext", "UNTRUSTED_DATA", "\"statusAtIntake\":\"FIRING\"", "receivedAt", "[REDACTED]")
                    .doesNotContain("sensitive"));
            return new DiagnosticModel.Turn("{}", List.of());
        };
        assertThatThrownBy(() -> runtime(model, tools(), AgentLimits.defaults(), TestAuthorization.ALLOW)
                .execute(task, run)).extracting("code").isEqualTo("AGENT_REPORT_INVALID");
    }

    @Test
    void oversizedToolResultIsRecoverableFeedbackInsteadOfKillingTheRun() {
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            int current = round.getAndIncrement();
            if (current == 0)
                return new DiagnosticModel.Turn(
                        null, List.of(new DiagnosticModel.Call("huge", "query_metrics",
                                "{\"name\":\"pool\",\"kind\":\"GAUGE\"}")));
            if (current == 1) {
                assertThat(messages.getLast().content())
                        .contains("AGENT_TOOL_RESULT_LIMIT", "retryHint", "分页", "缩小时间窗")
                        .doesNotContain("evidenceId");
                return new DiagnosticModel.Turn(null, List.of(query));
            }
            return new DiagnosticModel.Turn(null, List.of(reportCall(journal.evidenceId)));
        };
        DiagnosticTools limitThenSucceed = (scope, call, active) -> {
            if (call.id().equals("huge"))
                throw new BusinessException(
                        "AGENT_TOOL_RESULT_LIMIT", "too large", HttpStatus.UNPROCESSABLE_ENTITY);
            return new DiagnosticTools.Result("CLICKHOUSE_LOGS", "timeout", true, Set.of("orders"));
        };
        runtime(model, limitThenSucceed, AgentLimits.defaults(), TestAuthorization.ALLOW).execute(task, run);
        assertThat(journal.saved).isNotNull();
        assertThat(journal.events).contains("TOOL_ERROR", "REPORT_DRAFT");
    }

    @Test
    void readonlyFailureReturnsStructuredErrorWithoutEvidenceAndConsumesBudget() {
        var evidence = new RunEvidence(task, run);
        var budget = new RunBudget(new AgentLimits(8, 1, 60000, 16000));
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            if (rounds.getAndIncrement() > 0) {
                assertThat(messages.getLast().content()).contains("errorCode", "TELEMETRY_UNAVAILABLE", "retryHint");
                assertThat(evidence.hasCurrentRunObservationQuery()).isFalse();
            }
            return new DiagnosticModel.Turn(null, List.of(new DiagnosticModel.Call("c" + rounds.get(), "query_logs", "{}")));
        };
        DiagnosticTools unavailable = (scope, call, active) -> {
            throw new BusinessException("TELEMETRY_UNAVAILABLE", "secret downstream payload", HttpStatus.SERVICE_UNAVAILABLE);
        };
        assertThatThrownBy(
                        () ->
                                runtime(model, unavailable, AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run,
                                                new AnalysisContext(evidence, budget, ToolDefinitions.rootNames())))
                .extracting("code").isEqualTo("AGENT_TOOL_BUDGET");
        assertThat(journal.evidenceWrites).isZero();
        assertThat(journal.events).contains("TOOL_ERROR");
    }

    @Test
    void invalidJsonCanBeCorrectedAndDiagnosisStillCompletes() {
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            int current = round.getAndIncrement();
            if (current == 0) return new DiagnosticModel.Turn(null, List.of(new DiagnosticModel.Call("bad", "query_logs", "{")));
            if (current == 1) {
                assertThat(messages.getLast().content()).contains("AGENT_TOOL_INVALID", "retryHint");
                return new DiagnosticModel.Turn(null, List.of(query));
            }
            return new DiagnosticModel.Turn(null, List.of(reportCall(journal.evidenceId)));
        };
        runtime(model, tools(), AgentLimits.defaults(),
                new ReadOnlyGuardrail(new ToolPolicy(Map.of("query_logs", ToolPolicy.Decision.AUTO))))
                .execute(task, run);
        assertThat(journal.saved).isNotNull();
        assertThat(journal.evidenceWrites).isEqualTo(1);
        assertThat(journal.events).contains("TOOL_ERROR", "REPORT_DRAFT");
        assertThat(journal.summaries.get("TOOL_ERROR")).contains("AGENT_TOOL_INVALID").doesNotContain("[call:");
        assertThat(journal.summaries.get("TOOL_STARTED")).doesNotContain("call1").contains("query_logs");
        assertThat(journal.summaries.get("RUN_METRICS")).contains("\"toolCalls\"").doesNotContain("delegationWaitMs", "\"scope\"");
    }

    @Test
    void errorsBeforeAnyObservationRemainFatal() {
        for (String code : List.of("LEASE_LOST", "AGENT_SCOPE_DENIED", "AGENT_INTERRUPTED", "AGENT_TOOL_DENIED")) {
            DiagnosticTools denied = (scope, call, active) -> {
                throw new BusinessException(code, "denied", HttpStatus.SERVICE_UNAVAILABLE);
            };
            assertThatThrownBy(
                            () ->
                                    runtime((messages, limits) -> new DiagnosticModel.Turn(null, List.of(query)),
                                            denied, AgentLimits.defaults(), TestAuthorization.ALLOW)
                                            .execute(task, run))
                    .extracting("code").isEqualTo(code);
        }
        assertThat(journal.events).doesNotContain("TOOL_ERROR");
    }

    @Test
    void outOfScopeReadIsFeedbackWhileOtherConcurrentCallsKeepTheirResults() {
        var executed = java.util.Collections.synchronizedList(new ArrayList<String>());
        DiagnosticTools tools = (scope, call, active) -> {
            executed.add(call.id());
            return new DiagnosticTools.Result("CLICKHOUSE_LOGS", "deadline", true, Set.of("orders"));
        };
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = new DiagnosticModel() {
            public Turn chat(List<Message> messages, AgentLimits limits) {
                if (round.getAndIncrement() == 0) {
                    assertThat(executed).isEmpty();
                    return new Turn(null, List.of(query, new Call("denied", "query_logs", "{\"service\":\"inventory\"}"),
                            new Call("tail", "query_logs", "{}")));
                }
                var replies = messages.stream().filter(m -> "tool".equals(m.role())).toList();
                assertThat(replies).extracting(Message::callId).containsExactly(query.id(), "denied", "tail");
                assertThat(replies.get(1).content()).contains("AGENT_SCOPE_DENIED").doesNotContain("evidenceId");
                assertThat(replies.get(0).content()).contains("evidenceId");
                assertThat(replies.get(2).content()).contains("evidenceId");
                return new Turn(null, List.of(reportCall(journal.evidenceId)));
            }
        };
        runtime(model, tools, AgentLimits.defaults(), TestAuthorization.ALLOW).execute(task, run);
        assertThat(executed).containsExactlyInAnyOrder(query.id(), "tail");
        assertThat(journal.evidenceWrites).isEqualTo(2);
        assertThat(journal.saved).isNotNull();
        assertThat(journal.events).contains("TOOL_ERROR", "REPORT_DRAFT").doesNotContain("REPORT_ONLY");
    }

    @Test
    void bfsAuthorizedDownstreamServiceCanBeQueriedThroughSearchTraces() {
        var evidence = new RunEvidence(task, run);
        evidence.initializeService("orders");
        evidence.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "CLICKHOUSE_QUERY_TOPOLOGY",
                        """
                        {"observations":{"nodes":[{"service":"orders"},{"service":"payments"}],
                          "edges":[{"source":"orders","target":"payments"}]}}
                        """,
                        true,
                        Set.of()));
        String trace = "0123456789abcdef0123456789abcdef";
        var scopes = java.util.Collections.synchronizedList(new ArrayList<String>());
        DiagnosticTools tools = (scope, call, active) -> {
            scopes.add(scope.service());
            return new DiagnosticTools.Result(
                    "CLICKHOUSE_SEARCH_TRACES", "trace", true, Set.of(scope.service()), Set.of(trace));
        };
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            if (round.getAndIncrement() == 0)
                return new DiagnosticModel.Turn(null,
                        List.of(new DiagnosticModel.Call("downstream", "search_traces",
                                "{\"service\":\"payments\"}")));
            UUID id = journal.evidenceId;
            return new DiagnosticModel.Turn(null, List.of(reportCall(
                    new DiagnosticReport(
                            DiagnosticReport.Verdict.CANDIDATES,
                            "下游支付候选",
                            List.of("payments"),
                            List.of(new DiagnosticReport.Hypothesis("下游超时", List.of(id))),
                            List.of(),
                            List.of("覆盖未知"),
                            List.of(),
                            List.of(),
                            List.of(new DiagnosticReport.SuspectedSource("payments", List.of(id))),
                            List.of(new DiagnosticReport.RelatedTrace(trace, List.of(id)))))));
        };
        runtime(model, tools, AgentLimits.defaults(), TestAuthorization.ALLOW)
                .execute(task, run,
                        new AnalysisContext(evidence, new RunBudget(AgentLimits.defaults()), ToolDefinitions.rootNames()));
        assertThat(scopes).containsExactly("payments");
        assertThat(journal.saved).isNotNull();
        assertThat(journal.saved.suspectedSources().getFirst().service()).isEqualTo("payments");
    }

    @Test
    void crossServiceDispatchUsesSavedGraphAndOriginalWindow() {
        var evidence = new RunEvidence(task, run);
        evidence.initializeService("orders");
        evidence.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "CLICKHOUSE_QUERY_TOPOLOGY",
                        """
            {"observations":{"nodes":[{"service":"orders"},{"service":"db"}],"edges":[{"source":"orders","target":"db"}]}}
            """,
                        true,
                        Set.of()));
        var original = journal.checkActive(task, run);
        DiagnosticTools querying =
                (scope, call, active) -> {
                    assertThat(scope.service()).isEqualTo("db");
                    assertThat(scope.start()).isEqualTo(original.start());
                    assertThat(scope.end()).isEqualTo(original.end());
                    assertThat(call.arguments()).isEqualTo("{}");
                    return new DiagnosticTools.Result("CLICKHOUSE_LOGS", "empty", false, Set.of());
                };
        assertThatThrownBy(
                        () ->
                                runtime((messages, limits) -> new DiagnosticModel.Turn(null,
                                                List.of(new DiagnosticModel.Call("query", "query_logs", "{\"service\":\"db\"}"))),
                                        querying, new AgentLimits(1, 2, 60000, 16000), TestAuthorization.ALLOW)
                                        .execute(task, run,
                                                new AnalysisContext(evidence, new RunBudget(AgentLimits.defaults()), ToolDefinitions.rootNames())))
                .extracting("code").isEqualTo("AGENT_ROUND_BUDGET");
        assertThat(journal.evidenceWrites).isEqualTo(1);
    }

    @Test
    void prefetchRunsFiveBundlesWithBoundedConcurrencyAndCountsAsObservationQuery() {
        var started = new java.util.concurrent.CountDownLatch(5);
        var release = new java.util.concurrent.CountDownLatch(1);
        var maxActive = new java.util.concurrent.atomic.AtomicInteger();
        var active = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticTools tools = (scope, call, control) -> {
            // Register activity before releasing the latch: otherwise the releaser can let the
            // first two calls finish before the third increments, making maxActive observe 2.
            maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            started.countDown();
            try {
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("prefetch blocked");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            } finally {
                active.decrementAndGet();
            }
            return new DiagnosticTools.Result(
                    call.name().equals("list_metrics") ? "CLICKHOUSE_LIST_METRICS" : "CLICKHOUSE_LOGS",
                    call.name().equals("list_metrics") ? "{}" : "{\"rows\":[]}",
                    true,
                    Set.of("orders"));
        };
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            if (round.getAndIncrement() == 0) {
                assertThat(messages).anySatisfy(message -> assertThat(message.content()).contains("prefetchedEvidenceIndex"));
                assertThat(journal.prefetchEvidence).hasSize(5);
                assertThat(journal.observationReady).isTrue();
                return new DiagnosticModel.Turn(null, List.of(reportCall(journal.prefetchEvidence.getFirst())));
            }
            return new DiagnosticModel.Turn(null, List.of(reportCall(journal.prefetchEvidence.getFirst())));
        };
        Thread releaser = Thread.ofVirtual().start(() -> {
            try {
                started.await(5, java.util.concurrent.TimeUnit.SECONDS);
                release.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        var runtime = new DiagnosticRuntime(model, tools, journal, json, AgentLimits.defaults(), "diagnose", TestAuthorization.ALLOW, true);
        runtime.execute(task, run);
        assertThat(maxActive.get()).isEqualTo(5);
        assertThat(journal.prefetches).isEqualTo(5);
        assertThat(journal.saved).isNotNull();
    }

    @Test
    void concurrentFanoutPairsResultsByCallIdAndBoundsConcurrency() {
        var active = new java.util.concurrent.atomic.AtomicInteger();
        var maxActive = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticTools tools = (scope, call, control) -> {
            maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            } finally {
                active.decrementAndGet();
            }
            return new DiagnosticTools.Result("CLICKHOUSE_LOGS", "result-" + call.id(), true, Set.of("orders"));
        };
        var calls = new ArrayList<DiagnosticModel.Call>();
        for (int i = 0; i < 6; i++)
            calls.add(new DiagnosticModel.Call("call" + i, "query_logs", "{}"));
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            if (round.getAndIncrement() == 0) return new DiagnosticModel.Turn(null, calls);
            var replies = messages.stream().filter(m -> m.role().equals("tool")).toList();
            assertThat(replies).hasSize(6);
            for (int i = 0; i < 6; i++) {
                assertThat(replies.get(i).callId()).isEqualTo("call" + i);
                assertThat(replies.get(i).content()).contains("result-call" + i);
            }
            UUID id = UUID.fromString(parse(replies.getFirst().content()).get("evidenceId").asText());
            return new DiagnosticModel.Turn(null, List.of(reportCall(id)));
        };
        runtime(model, tools, new AgentLimits(2, 10, 60000, 16000), TestAuthorization.ALLOW).execute(task, run);
        assertThat(maxActive.get()).isBetween(2, DiagnosticRuntime.MAX_PARALLEL_TOOLS);
        assertThat(journal.evidenceWrites).isEqualTo(6);
        assertThat(journal.saved).isNotNull();
    }

    @Test
    void tokenCapStopsBeforeAnotherModelCallAndFailsHonestly() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            calls.incrementAndGet();
            return new DiagnosticModel.Turn(
                    null,
                    List.of(query),
                    new DiagnosticModel.Usage(60, 40, 100, "tool_calls"));
        };
        var caps =
                new ModelCaps(100, new java.math.BigDecimal("10"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        assertThatThrownBy(
                        () ->
                                runtime(model, tools(), AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run, context(AgentLimits.defaults(), caps)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("AGENT_TOKEN_BUDGET"));
        assertThat(calls).hasValue(1);
        assertThat(journal.events).contains("MODEL_BUDGET_STOP");
        assertThat(journal.saved).isNull();
    }

    @Test
    void costCapStopsBeforeAnotherModelCallAndFailsHonestly() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            calls.incrementAndGet();
            return new DiagnosticModel.Turn(
                    null,
                    List.of(query),
                    new DiagnosticModel.Usage(300, 200, 500, "tool_calls"));
        };
        var caps =
                new ModelCaps(
                        1_000_000,
                        new java.math.BigDecimal("0.0005"),
                        new java.math.BigDecimal("1.0"),
                        new java.math.BigDecimal("1.0"));
        assertThatThrownBy(
                        () ->
                                runtime(model, tools(), AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run, context(AgentLimits.defaults(), caps)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("AGENT_COST_BUDGET"));
        assertThat(calls).hasValue(1);
        assertThat(journal.events).contains("MODEL_BUDGET_STOP");
    }

    @Test
    void unknownUsageIsChargedConservativelyInsteadOfZeroAndCanExhaustTheCap() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            calls.incrementAndGet();
            return new DiagnosticModel.Turn(null, List.of(query));
        };
        var caps =
                new ModelCaps(1000, new java.math.BigDecimal("10"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        assertThatThrownBy(
                        () ->
                                runtime(model, tools(), AgentLimits.defaults(), TestAuthorization.ALLOW)
                                        .execute(task, run, context(AgentLimits.defaults(), caps)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("AGENT_TOKEN_BUDGET"));
        assertThat(calls).hasValue(1);
        assertThat(journal.events).contains("MODEL_BUDGET_STOP");
        assertThat(journal.summaries.get("MODEL_BUDGET_STOP")).isEqualTo("AGENT_TOKEN_BUDGET");
        assertThat(journal.lastUsage).isNull();
    }

    @Test
    void finalTurnMayStillSaveAReportWhenTheCapIsReachedAndTheActualModelIsRecorded() {
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            int round = rounds.incrementAndGet();
            if (round == 1)
                return new DiagnosticModel.Turn(
                        null,
                        List.of(query),
                        new DiagnosticModel.Usage(30, 20, 50, "tool_calls"),
                        "primary-chat");
            assertThat(journal.evidenceId).isNotNull();
            return new DiagnosticModel.Turn(
                    null,
                    List.of(reportCall(journal.evidenceId)),
                    new DiagnosticModel.Usage(30, 20, 50, "tool_calls"),
                    "backup-chat");
        };
        var caps =
                new ModelCaps(100, new java.math.BigDecimal("10"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        var limits = AgentLimits.defaults();
        runtime(model, tools(), limits, TestAuthorization.ALLOW)
                .execute(task, run, context(limits, caps));
        assertThat(rounds).hasValue(2);
        assertThat(journal.saved).isNotNull();
        assertThat(journal.lastModel).isEqualTo("backup-chat");
        assertThat(journal.events).contains("MODEL_BUDGET_STOP", "REPORT_DRAFT");
    }

    private AnalysisContext context(AgentLimits limits, ModelCaps caps) {
        return new AnalysisContext(
                new RunEvidence(task, run),
                new RunBudget(limits, caps),
                ToolDefinitions.rootNames());
    }

    private static class Journal implements AgentJournal {
        String roundState; UUID roundId; DiagnosticModel.Usage lastUsage; String lastModel;
        public void modelStart(UUID id,UUID task,UUID run,int round,String mode) { roundId=id; roundState="STARTED"; }
        public void modelFinish(UUID id,String state,DiagnosticModel.Usage usage,long ms) { assertThat(id).isEqualTo(roundId); roundState=state; lastUsage=usage; }
        public void modelFinish(UUID id,String state,DiagnosticModel.Usage usage,long ms,String model) { lastModel=model; modelFinish(id,state,usage,ms); }
        List<AgentJournal.AlertContext> alerts = List.of();
        public List<AgentJournal.AlertContext> alertContext(UUID task) { return alerts; }

        UUID evidenceId;
        int evidenceWrites;
        int prefetches;
        boolean observationReady;
        final List<UUID> prefetchEvidence = new ArrayList<>();
        final Map<UUID, DiagnosticTools.Result> results = new HashMap<>();
        boolean cancelled;
        Instant windowEnd = Instant.parse("2026-01-01T00:01:00Z");
        String status = "RUNNING";
        DiagnosticReport saved;
        List<String> events = new ArrayList<>();
        Map<String,String> summaries = new HashMap<>();

        public TaskView checkActive(UUID task, UUID run) {
            if (cancelled) throw new BusinessException("LEASE_LOST", "inactive", HttpStatus.CONFLICT);
            return new TaskView(task, "timeout", "orders", Instant.parse("2026-01-01T00:00:00Z"),
                    windowEnd, status, "admin", Instant.EPOCH, null);
        }

        public void event(UUID task, UUID run, String type, String summary) {
            checkActive(task, run);
            events.add(type);
            summaries.put(type, summary);
        }

        public void event(UUID task, UUID run, String type, String summary, UUID invocation) {
            event(task, run, type, summary);
        }

        public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result, UUID invocation) {
            checkActive(task, run);
            evidenceWrites++;
            evidenceId = UUID.randomUUID();
            results.put(evidenceId, result);
            if (ToolDefinitions.observationSource(result.source())) observationReady = true;
            if (roundState == null) {
                // Prefetch happens before the first model invocation.
                prefetches++;
                prefetchEvidence.add(evidenceId);
            }
            return evidenceId;
        }

        public void report(UUID task, UUID run, DiagnosticReport report) {
            checkActive(task, run);
            saved = report;
        }
    }
}

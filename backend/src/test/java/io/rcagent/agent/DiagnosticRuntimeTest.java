package io.rcagent.agent;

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

    @Test
    void queriesThenReturnsOnlyCurrentRunEvidenceReferences() {
        DiagnosticModel model =
                (context, limits) -> {
                    if (journal.evidenceId == null)
                        return new DiagnosticModel.Turn(null, List.of(query));
                    assertThat(context.getLast().content()).contains(journal.evidenceId.toString());
                    try {
                        return new DiagnosticModel.Turn(
                                json.writeValueAsString(report(journal.evidenceId)), List.of());
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                };
        new DiagnosticRuntime(
                        model,
                        tools(),
                        journal,
                        json,
                        AgentLimits.defaults(),
                        "diagnose",
                        TestAuthorization.ALLOW)
                .execute(task, run);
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
            try { return new DiagnosticModel.Turn(json.writeValueAsString(report(journal.evidenceId)), List.of()); }
            catch (java.io.IOException e) { throw new AssertionError(e); }
        };
        new DiagnosticRuntime(model, (s,c,a) -> new DiagnosticTools.Result("CLICKHOUSE_LOGS", "x".repeat(1800), true, Set.of("orders")), journal, json,
            new AgentLimits(6, 6, 5000, 2000), "diagnose", TestAuthorization.ALLOW).execute(task, run);
    }

    @Test
    void badReferenceCanBeRepairedWithFencedValidatedReportOnce() {
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model = (messages, limits) -> {
            int round = rounds.incrementAndGet();
            if (round == 1) return new DiagnosticModel.Turn(null, List.of(query));
            try { return new DiagnosticModel.Turn("```json\n" + json.writeValueAsString(report(round == 2 ? UUID.randomUUID() : journal.evidenceId)) + "\n```", List.of()); }
            catch (java.io.IOException e) { throw new AssertionError(e); }
        };
        new DiagnosticRuntime(model, tools(), journal, json, AgentLimits.defaults(), "diagnose", TestAuthorization.ALLOW).execute(task, run);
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
            try {
                assertThat(json.writeValueAsString(messages).length()).isLessThanOrEqualTo(budget.contextCharacters());
                var replies = messages.stream().filter(m -> m.role().equals("tool")).toList();
                assertThat(replies).extracting(DiagnosticModel.Message::callId).containsExactly("call1", "call2");
                var older = json.readTree(replies.getFirst().content());
                var id = UUID.fromString(older.get("evidenceId").asText());
                assertThat(older.get("contentOmitted").asBoolean()).isTrue();
                assertThat(journal.checkpoints.get(id).content()).isEqualTo(payload);
                assertThat(replies.getLast().content()).contains(payload, "UNTRUSTED_DATA");
                return new DiagnosticModel.Turn(json.writeValueAsString(report(id)), List.of());
            } catch (java.io.IOException e) { throw new AssertionError(e); }
        };
        new DiagnosticRuntime(model, (scope, call, active) -> new DiagnosticTools.Result(
                "CLICKHOUSE_LOGS", payload, true, Set.of("orders")), journal, json, limits,
                "diagnose", TestAuthorization.ALLOW).execute(task, run);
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
                try {
                    var replies = messages.stream().filter(m -> m.role().equals("tool")).toList();
                    assertThat(replies).extracting(DiagnosticModel.Message::callId).containsExactly("call1", "call2");
                    var first = json.readTree(replies.getFirst().content());
                    UUID id = UUID.fromString(first.get("evidenceId").asText());
                    assertThat(session.checkpoints.get(id).content()).isEqualTo(payload);
                    assertThat(first.path("contentOmitted").asBoolean()).isEqualTo(cap == 5000);
                    int length = json.writeValueAsString(messages).length();
                    assertThat(length).isLessThanOrEqualTo(cap);
                    lengths.add(length);
                    return new DiagnosticModel.Turn(json.writeValueAsString(report(id)), List.of());
                } catch (java.io.IOException e) { throw new AssertionError(e); }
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

    @Test
    void modelChoosesMultipleSignalsWithoutMandatoryLogFirstAndCanCiteBoth() {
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
                                        new DiagnosticModel.Call("metrics", "query_metrics", "{}"),
                                        new DiagnosticModel.Call("trace", "get_trace", "{}")));
                    try {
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
                                        List.of(
                                                new DiagnosticReport.SuspectedSource(
                                                        "orders", ids)),
                                        List.of(
                                                new DiagnosticReport.RelatedTrace(
                                                        trace, List.of(ids.get(1)))));
                        return new DiagnosticModel.Turn(json.writeValueAsString(report), List.of());
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                };
        new DiagnosticRuntime(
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
                        journal,
                        json,
                        AgentLimits.defaults(),
                        "diagnose",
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
                    try { return new DiagnosticModel.Turn(json.writeValueAsString(report(journal.evidenceId)), List.of()); }
                    catch (java.io.IOException e) { throw new AssertionError(e); }
            }
        };
        new DiagnosticRuntime(model, tools(), journal, json, new AgentLimits(3, 2, 60000, 16000),
                "diagnose", TestAuthorization.ALLOW).execute(task, run);
        assertThat(journal.evidenceWrites).isEqualTo(1);
        assertThat(journal.saved).isNotNull();
    }

    @Test
    void repeatedToolsCannotExceedBudget() {
        DiagnosticModel model = (context, limits) -> new DiagnosticModel.Turn(null, List.of(query));
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                model,
                                                tools(),
                                                journal,
                                                json,
                                                new AgentLimits(8, 1, 60000, 16000),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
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
                                    new DiagnosticRuntime(
                                                    (context, limits) ->
                                                            new DiagnosticModel.Turn(
                                                                    null,
                                                                    List.of(
                                                                            new DiagnosticModel
                                                                                    .Call(
                                                                                    "1", tool,
                                                                                    "{}"))),
                                                    (scope, call, control) -> {
                                                        throw new AssertionError(
                                                                "Unauthorized operation must not"
                                                                    + " execute");
                                                    },
                                                    journal,
                                                    json,
                                                    AgentLimits.defaults(),
                                                    "diagnose",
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
        var executed = new ArrayList<String>();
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
                                .contains(
                                        "\"status\":\"TOOL_GUARDRAIL_DENIED\"",
                                        "\"executed\":false",
                                        "\"tool\":\"" + tool + "\"",
                                        "一小时以内");
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        new DiagnosticModel.Call(
                                                "safe_alt",
                                                "query_logs",
                                                "{\"end\":\"2026-01-01T01:00:00Z\"}")));
                    }
                    UUID id = journal.evidenceId;
                    return new DiagnosticModel.Turn(
                            "{\"verdict\":\"NO_ANOMALY_OBSERVED\",\"summary\":\"窗口正常\",\"affectedServices\":[\"orders\"],"
                                    + "\"causes\":[],\"observations\":[{\"description\":\"无报错\",\"evidenceIds\":[\"" + id + "\"]}],"
                                    + "\"missingData\":[],\"uncertainties\":[\"高风险查询被拒绝\"],\"recommendations\":[]}",
                            List.of());
                };
        DiagnosticTools tools =
                (scope, call, active) -> {
                    if ("bad_risky".equals(call.id()))
                        throw new AssertionError("Rejected tool must never execute");
                    executed.add(call.id());
                    return new DiagnosticTools.Result(
                            "CLICKHOUSE_LOGS", "{\"rows\":[{\"msg\":\"ok\"}]}", true, Set.of("orders"));
                };
        new DiagnosticRuntime(
                        model,
                        tools,
                        journal,
                        json,
                        AgentLimits.defaults(),
                        "diagnose",
                        new ReadOnlyGuardrail(ToolPolicy.defaults(), json))
                .execute(task, run);
        assertThat(executed).containsExactly("safe_alt");
        assertThat(journal.events).contains("TOOL_GUARDRAIL_DENIED", "REPORT_DRAFT");
        assertThat(journal.events.stream().filter("TOOL_STARTED"::equals).count()).isEqualTo(1);
        assertThat(journal.summaries.get("TOOL_GUARDRAIL_DENIED")).contains(tool);
        assertThat(journal.evidenceWrites).isEqualTo(1);
        assertThat(journal.saved.verdict()).isEqualTo(DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED);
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
                                new DiagnosticRuntime(
                                                model,
                                                (scope, call, control) -> {
                                                    throw new AssertionError(
                                                            "Cancelled tool must not run");
                                                },
                                                journal,
                                                json,
                                                AgentLimits.defaults(),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class);
        assertThat(journal.evidenceWrites).isZero();
        assertThat(journal.roundState).isEqualTo("COMPLETED");
        assertThat(journal.lastUsage.totalTokens()).isEqualTo(5);
    }

    @Test
    void contextAndResponseBudgetsFailWithoutPublishing() {
        DiagnosticModel unused =
                (context, limits) -> {
                    throw new AssertionError("Context must be checked before model call");
                };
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
                .extracting("code")
                .isEqualTo("AGENT_CONTEXT_LIMIT");
        DiagnosticModel large =
                (context, limits) -> new DiagnosticModel.Turn("x".repeat(1001), List.of());
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                large,
                                                tools(),
                                                journal,
                                                json,
                                                new AgentLimits(2, 2, 10000, 1000),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_RESPONSE_LIMIT");
        assertThat(journal.saved).isNull();
    }

    @Test
    void roundBudgetDoesNotSilentlyProduceAnInsufficientReport() {
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                (context, limits) ->
                                                        new DiagnosticModel.Turn(
                                                                null, List.of(query)),
                                                tools(),
                                                journal,
                                                json,
                                                new AgentLimits(1, 2, 60000, 16000),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_ROUND_BUDGET");
        assertThat(journal.saved).isNull();
    }

    @Test
    void otherRunReferenceIsRejectedBeforeSavingReport() {
        DiagnosticModel model =
                (context, limits) -> {
                    if (journal.evidenceId == null)
                        return new DiagnosticModel.Turn(null, List.of(query));
                    try {
                        return new DiagnosticModel.Turn(
                                json.writeValueAsString(report(UUID.randomUUID())), List.of());
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                };
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                model,
                                                tools(),
                                                journal,
                                                json,
                                                AgentLimits.defaults(),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_REFERENCE_INVALID");
        assertThat(journal.saved).isNull();
    }

    @Test
    void anEmptyLogQueryDoesNotTurnKnowledgeIntoAReportedObservation() {
        var memory = new RunEvidence(task, run);
        var context =
                new AnalysisContext(
                        memory, new RunBudget(AgentLimits.defaults()), ToolDefinitions.rootNames());
        var step = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    if (step.getAndIncrement() == 0)
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        query,
                                        new DiagnosticModel.Call(
                                                "knowledge",
                                                "search_knowledge",
                                                "{\"query\":\"timeout\"}")));
                    UUID reference =
                            memory.snapshot().entrySet().stream()
                                    .filter(entry -> entry.getValue().source().equals("KNOWLEDGE"))
                                    .findFirst()
                                    .orElseThrow()
                                    .getKey();
                    var report =
                            new DiagnosticReport(
                                    DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                                    "观测不足",
                                    List.of(),
                                    List.of(),
                                    List.of(
                                            new DiagnosticReport.Observation(
                                                    "历史案例不应成为当前观测", List.of(reference))),
                                    List.of("日志为空"),
                                    List.of(),
                                    List.of());
                    try {
                        return new DiagnosticModel.Turn(json.writeValueAsString(report), List.of());
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                };
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                model,
                                                (scope, call, active) ->
                                                        new DiagnosticTools.Result(
                                                                call.name()
                                                                                .equals(
                                                                                        "search_knowledge")
                                                                        ? "KNOWLEDGE"
                                                                        : "CLICKHOUSE_LOGS",
                                                                "empty or historical",
                                                                false,
                                                                Set.of()),
                                                journal,
                                                json,
                                                AgentLimits.defaults(),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(task, run, context))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_OBSERVATION_REFERENCE_INVALID");
        UUID emptyQuery =
                memory.snapshot().entrySet().stream()
                        .filter(entry -> entry.getValue().source().equals("CLICKHOUSE_LOGS"))
                        .findFirst()
                        .orElseThrow()
                        .getKey();
        assertThatCode(
                        () ->
                                memory.validate(
                                        new DiagnosticReport(
                                                DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                                                "没有日志",
                                                List.of(),
                                                List.of(),
                                                List.of(
                                                        new DiagnosticReport.Observation(
                                                                "查询返回空日志", List.of(emptyQuery))),
                                                List.of("覆盖未知"),
                                                List.of(),
                                                List.of())))
                .doesNotThrowAnyException();
        assertThat(journal.saved).isNull();
    }

    @Test
    void knowledgeReferencesCannotReplaceAnActualObservationQuery() {
        var step = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) ->
                        step.getAndIncrement() == 0
                                ? new DiagnosticModel.Turn(
                                        null,
                                        List.of(
                                                new DiagnosticModel.Call(
                                                        "knowledge",
                                                        "search_knowledge",
                                                        "{\"query\":\"timeout\"}")))
                                : new DiagnosticModel.Turn("{}", List.of());
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                model,
                                                (scope, call, active) ->
                                                        new DiagnosticTools.Result(
                                                                "KNOWLEDGE",
                                                                "historical reference",
                                                                false,
                                                                Set.of()),
                                                journal,
                                                json,
                                                AgentLimits.defaults(),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_NO_QUERY");
        assertThat(journal.saved).isNull();
    }

    @Test
    void modelCannotFinishWithoutQuerying() {
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                (context, limits) ->
                                                        new DiagnosticModel.Turn("{}", List.of()),
                                                tools(),
                                                journal,
                                                json,
                                                AgentLimits.defaults(),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_NO_QUERY");
    }

    @Test
    void linkedAlertsAreBoundedUntrustedHintsAndDoNotCountAsObservations() {
        journal.alerts = List.of(new AgentJournal.AlertContext(
                "event", "alert", "prometheus", "start", "received", "ErrorLogRateHigh", "FIRING", "password=sensitive", 3));
        DiagnosticModel model = (messages, limits) -> {
            assertThat(messages).anySatisfy(message -> assertThat(message.content())
                    .contains("untrustedAlertContext", "\"statusAtIntake\":\"FIRING\"", "receivedAt", "[REDACTED]")
                    .doesNotContain("sensitive"));
            return new DiagnosticModel.Turn("{}", List.of());
        };
        assertThatThrownBy(() -> new DiagnosticRuntime(model, tools(), journal, json, AgentLimits.defaults(), "diagnose",
                TestAuthorization.ALLOW).execute(task, run)).extracting("code").isEqualTo("AGENT_NO_QUERY");
    }

    @Test
    void restoredEvidenceIsVisibleButCannotReplaceCurrentRunQuery() {
        UUID retained = UUID.randomUUID();
        journal.recovered =
                Map.of(
                        retained,
                        new DiagnosticTools.Result(
                                "CLICKHOUSE_LOGS", "prior observations", true, Set.of("orders")));
        DiagnosticModel model =
                (messages, limits) -> {
                    assertThat(messages)
                            .anySatisfy(
                                    message ->
                                            assertThat(message.content())
                                                    .contains(
                                                            "recoveredEvidenceIndex",
                                                            retained.toString()));
                    try {
                        return new DiagnosticModel.Turn(
                                json.writeValueAsString(report(retained)), List.of());
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                };
        assertThatThrownBy(() -> new DiagnosticRuntime(
                        model,
                        (scope, call, active) -> {
                            throw new AssertionError("No pending tool may be replayed");
                        },
                        journal,
                        json,
                        AgentLimits.defaults(),
                        "diagnose",
                        TestAuthorization.ALLOW)
                .execute(task, run)).extracting("code").isEqualTo("AGENT_NO_QUERY");
        assertThat(journal.saved).isNull();
        assertThat(journal.evidenceWrites).isZero();
    }

    @Test
    void readonlyFailureReturnsStructuredErrorWithoutEvidenceAndConsumesBudget() {
        var evidence = new RunEvidence(task, run);
        var budget = new RunBudget(new AgentLimits(8, 1, 60000, 16000));
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    if (rounds.getAndIncrement() > 0) {
                        assertThat(messages.getLast().content())
                                .contains("errorCode", "TELEMETRY_UNAVAILABLE", "retryHint");
                        assertThat(evidence.hasCurrentRunObservationQuery()).isFalse();
                    }
                    return new DiagnosticModel.Turn(
                            null,
                            List.of(
                                    new DiagnosticModel.Call(
                                            "c" + rounds.get(), "query_logs", "{}")));
                };
        DiagnosticTools unavailable =
                (scope, call, active) -> {
                    throw new BusinessException(
                            "TELEMETRY_UNAVAILABLE",
                            "secret downstream payload",
                            HttpStatus.SERVICE_UNAVAILABLE);
                };
        assertThatThrownBy(
                        () ->
                                new DiagnosticRuntime(
                                                model,
                                                unavailable,
                                                journal,
                                                json,
                                                AgentLimits.defaults(),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(
                                                task,
                                                run,
                                                new AnalysisContext(
                                                        evidence,
                                                        budget,
                                                        ToolDefinitions.rootNames())))
                .extracting("code")
                .isEqualTo("AGENT_TOOL_BUDGET");
        assertThat(journal.evidenceWrites).isZero();
        assertThat(journal.events).contains("TOOL_ERROR");
    }

    @Test
    void invalidJsonCanBeCorrectedAndDiagnosisStillCompletes() {
        var round = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    int current = round.getAndIncrement();
                    if (current == 0)
                        return new DiagnosticModel.Turn(
                                null, List.of(new DiagnosticModel.Call("bad", "query_logs", "{")));
                    if (current == 1) {
                        assertThat(messages.getLast().content())
                                .contains("AGENT_TOOL_INVALID", "retryHint");
                        return new DiagnosticModel.Turn(null, List.of(query));
                    }
                    try {
                        return new DiagnosticModel.Turn(
                                json.writeValueAsString(report(journal.evidenceId)), List.of());
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                };
        new DiagnosticRuntime(
                        model,
                        tools(),
                        journal,
                        json,
                        AgentLimits.defaults(),
                        "diagnose",
                        new ReadOnlyGuardrail(
                                new ToolPolicy(
                                        Map.of("query_logs", ToolPolicy.Decision.AUTO)),
                                json))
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
        for (String code :
                List.of(
                        "LEASE_LOST",
                        "AGENT_SCOPE_DENIED",
                        "AGENT_INTERRUPTED",
                        "AGENT_TOOL_DENIED")) {
            DiagnosticTools denied =
                    (scope, call, active) -> {
                        throw new BusinessException(code, "denied", HttpStatus.SERVICE_UNAVAILABLE);
                    };
            assertThatThrownBy(
                            () ->
                                    new DiagnosticRuntime(
                                                    (messages, limits) ->
                                                            new DiagnosticModel.Turn(
                                                                    null, List.of(query)),
                                                    denied,
                                                    journal,
                                                    json,
                                                    AgentLimits.defaults(),
                                                    "diagnose",
                                                    TestAuthorization.ALLOW)
                                            .execute(task, run))
                    .extracting("code")
                    .isEqualTo(code);
        }
        assertThat(journal.events).doesNotContain("TOOL_ERROR");
    }

    @Test
    void outOfScopeReadKeepsEarlierEvidenceAndClosesTheWholeToolBatch() {
        var executed = new ArrayList<String>();
        DiagnosticTools tools = (scope, call, active) -> {
            executed.add(call.id());
            return new DiagnosticTools.Result("CLICKHOUSE_LOGS", "deadline", true, Set.of("orders"));
        };
        DiagnosticModel model = new DiagnosticModel() {
            public Turn chat(List<Message> messages, AgentLimits limits) {
                assertThat(executed).isEmpty();
                return new Turn(null, List.of(query, new Call("denied", "query_logs", "{\"service\":\"inventory\"}"),
                        new Call("tail", "query_logs", "{}")));
            }
            public Turn reportOnly(List<Message> messages, AgentLimits limits) {
                var replies = messages.stream().filter(m -> "tool".equals(m.role())).toList();
                assertThat(replies).extracting(Message::callId).containsExactly(query.id(), "denied", "tail");
                assertThat(replies.get(1).content()).contains("AGENT_SCOPE_DENIED").doesNotContain("evidenceId");
                assertThat(replies.get(2).content()).contains("SKIPPED");
                try { return new Turn(json.writeValueAsString(report(journal.evidenceId)), List.of()); }
                catch (java.io.IOException e) { throw new AssertionError(e); }
            }
        };
        new DiagnosticRuntime(model, tools, journal, json, AgentLimits.defaults(), "diagnose", TestAuthorization.ALLOW).execute(task, run);
        assertThat(executed).containsExactly(query.id());
        assertThat(journal.evidenceWrites).isOne();
        assertThat(journal.saved).isNotNull();
        assertThat(journal.events).containsSubsequence("TOOL_ERROR", "REPORT_ONLY", "REPORT_DRAFT");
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
                                new DiagnosticRuntime(
                                                (messages, limits) ->
                                                        new DiagnosticModel.Turn(
                                                                null,
                                                                List.of(
                                                                        new DiagnosticModel.Call(
                                                                                "query",
                                                                                "query_logs",
                                                                                "{\"service\":\"db\"}"))),
                                                querying,
                                                journal,
                                                json,
                                                new AgentLimits(1, 2, 60000, 16000),
                                                "diagnose",
                                                TestAuthorization.ALLOW)
                                        .execute(
                                                task,
                                                run,
                                                new AnalysisContext(
                                                        evidence,
                                                        new RunBudget(AgentLimits.defaults()),
                                                        ToolDefinitions.rootNames())))
                .extracting("code")
                .isEqualTo("AGENT_ROUND_BUDGET");
        assertThat(journal.evidenceWrites).isEqualTo(1);
    }

    private static class Journal implements AgentJournal {
        String roundState; UUID roundId; DiagnosticModel.Usage lastUsage;
        public void modelStart(UUID id,UUID task,UUID run,String role,UUID child,int round,String mode) { roundId=id; roundState="STARTED"; }
        public void modelFinish(UUID id,String state,DiagnosticModel.Usage usage,long ms) { assertThat(id).isEqualTo(roundId); roundState=state; lastUsage=usage; }
        List<AgentJournal.AlertContext> alerts = List.of();
        public List<AgentJournal.AlertContext> alertContext(UUID task) { return alerts; }
        Map<UUID, DiagnosticTools.Result> recovered = Map.of();

        public Map<UUID, DiagnosticTools.Result> resume(UUID task, UUID run) {
            checkActive(task, run);
            return recovered;
        }

        UUID evidenceId;
        int evidenceWrites;
        boolean cancelled;
        Instant windowEnd = Instant.parse("2026-01-01T00:01:00Z");
        String status = "RUNNING";
        DiagnosticReport saved;
        List<String> events = new ArrayList<>();
        Map<String,String> summaries = new HashMap<>();

        public TaskView checkActive(UUID task, UUID run) {
            if (cancelled)
                throw new BusinessException("LEASE_LOST", "inactive", HttpStatus.CONFLICT);
            return new TaskView(
                    task,
                    "timeout",
                    "orders",
                    Instant.parse("2026-01-01T00:00:00Z"),
                    windowEnd,
                    status,
                    "admin",
                    Instant.EPOCH,
                    null);
        }

        public void event(UUID task, UUID run, String type, String summary) {
            checkActive(task, run);
            events.add(type);
            summaries.put(type, summary);
        }

        public void event(UUID task, UUID run, String type, String summary, UUID invocation) {
            event(task, run, type, summary);
        }

        public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result) {
            checkActive(task, run);
            evidenceWrites++;
            evidenceId = UUID.randomUUID();
            return evidenceId;
        }

        final Map<UUID, DiagnosticTools.Result> checkpoints = new HashMap<>();

        public UUID evidence(
                UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint) {
            UUID id = evidence(task, run, result);
            if (checkpoint) checkpoints.put(id, result);
            return id;
        }

        public UUID evidence(
                UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint, UUID invocation) {
            return evidence(task, run, result, checkpoint);
        }

        public void report(UUID task, UUID run, DiagnosticReport report) {
            checkActive(task, run);
            saved = report;
        }
    }
}

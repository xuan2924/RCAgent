package io.rcagent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.rcagent.agent.model.DiagnosticModel;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic smoke coverage for the operator-run harness itself: production runtime, fixture
 * tools, journal accounting and scorecard rendering, without a network or a model key.
 */
class EvalHarnessTest {
    static final String REPORT =
            """
            {"verdict":"INSUFFICIENT_EVIDENCE","summary":"synthetic","affectedServices":[],
             "causes":[],"observations":[],"missingData":["synthetic smoke"],"uncertainties":[],
             "recommendations":[]}
            """;

    @Test
    void harnessRunsTheProductionRuntimeWithFixtureToolsAndScoresTheRun() throws Exception {
        var benchmark = EvalCase.loadAll().stream()
                .filter(item -> item.id().equals("01-db-deadlock-pool-exhaustion"))
                .findFirst()
                .orElseThrow();
        var round = new AtomicInteger();
        DiagnosticModel model =
                (messages, limits) -> {
                    int index = round.getAndIncrement();
                    var usage =
                            new DiagnosticModel.Usage(
                                    index == 0 ? 10 : 30,
                                    index == 0 ? 4 : 10,
                                    index == 0 ? 14 : 40,
                                    index == 0 ? "TOOL_EXECUTION" : "STOP");
                    if (index == 0) {
                        return new DiagnosticModel.Turn(
                                null,
                                List.of(
                                        new DiagnosticModel.Call(
                                                "logs", "query_logs", "{\"severity\":\"ERROR\"}")),
                                usage);
                    }
                    return new DiagnosticModel.Turn(
                            null,
                            List.of(
                                    new DiagnosticModel.Call(
                                            "report", "submit_report", REPORT)),
                            usage);
                };
        var limits = AgentLimits.defaults();
        var budget = new RunBudget(limits);

        var result =
                EvalHarness.runCase(benchmark, model, false, false, false, limits, budget);

        assertThat(result.verdict()).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat(result.verdictMatched()).isFalse();
        assertThat(result.grounded())
                .as("a report without citations trivially references only run-owned evidence")
                .isTrue();
        assertThat(result.rounds()).isEqualTo(2);
        assertThat(result.tokens()).isEqualTo(54);
        assertThat(result.latencyMs()).isGreaterThanOrEqualTo(0);
        assertThat(result.error()).isNull();
    }

    @Test
    void disabledAblationFeaturesReturnUnavailableInsteadOfLeakingFixtureData() throws Exception {
        var benchmark = EvalCase.loadAll().stream()
                .filter(item -> item.id().equals("12-chinese-runbook-recall"))
                .findFirst()
                .orElseThrow();
        var task =
                new io.rcagent.task.TaskView(
                        UUID.randomUUID(),
                        "symptom",
                        "orders",
                        Instant.parse("2026-01-01T01:00:00Z"),
                        Instant.parse("2026-01-01T01:10:00Z"),
                        "RUNNING",
                        "eval",
                        Instant.now(),
                        null);

        var baselineTools = EvalHarness.fixtureTools(benchmark, false, false);
        var baseline =
                baselineTools.execute(
                        task,
                        new DiagnosticModel.Call(
                                "runbook", "search_knowledge", "{\"query\":\"连接池\"}"),
                        () -> {});
        assertThat(baseline.hasObservations()).isFalse();
        assertThat(baseline.content()).contains("UNAVAILABLE");

        var fullTools = EvalHarness.fixtureTools(benchmark, true, true);
        var full =
                fullTools.execute(
                        task,
                        new DiagnosticModel.Call(
                                "runbook", "search_knowledge", "{\"query\":\"连接池\"}"),
                        () -> {});
        assertThat(full.content()).contains("订单服务连接池耗尽处置 Runbook");
    }

    @Test
    void scorecardRendersBothMachineAndHumanViewsFromTheSameFacts() {
        var caseResult =
                new EvalScorecard.CaseResult(
                        "case-1",
                        "CANDIDATES",
                        "CANDIDATES",
                        "连接池耗尽",
                        true,
                        true,
                        true,
                        3,
                        120,
                        0.0001,
                        850,
                        1,
                        null);
        var variant =
                EvalScorecard.aggregate(
                        "full", true, true, true, List.of(caseResult));

        String json = EvalScorecard.json(List.of(variant), 1, "deepseek-chat");
        String markdown = EvalScorecard.markdown(List.of(variant), 1, "deepseek-chat");

        assertThat(json)
                .contains("\"rootCauseAccuracy\": 1.0")
                .contains("\"evidenceGroundingRate\": 1.0")
                .contains("\"avgRounds\": 3.0")
                .contains("\"avgTokens\": 120.0")
                .contains("\"latencyP95Ms\": 850.0");
        assertThat(markdown)
                .contains("| full | 100.00%")
                .contains("Top-1 根因准确率")
                .contains("case-1");
    }

    @Test
    void benchmarkSuiteCoversTheRequiredFaultFamilies() throws Exception {
        String all =
                EvalCase.loadAll().stream()
                        .map(item -> item.id() + " " + item.title())
                        .reduce("", (left, right) -> left + "\n" + right);

        assertThat(all)
                .contains("死锁")
                .contains("连接池")
                .contains("下游级联")
                .contains("错误发布")
                .contains("CPU")
                .contains("OOM")
                .contains("无异常")
                .contains("采样缺失")
                .contains("水位滞后")
                .contains("Runbook")
                .contains("多跳")
                .contains("护栏");
    }
}

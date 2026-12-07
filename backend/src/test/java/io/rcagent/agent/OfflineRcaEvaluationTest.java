package io.rcagent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.ToolDefinitions;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Deterministic offline RCA benchmark: no network, no model key, no external service. Every case is
 * replayed through the production runtime and the same guardrails, so evidence attribution, unread
 * citations, multi-hop scope and the budget fence regress in CI rather than only in prose.
 */
class OfflineRcaEvaluationTest {
    static final Instant START = Instant.parse("2026-01-01T01:00:00Z");
    static final Instant END = Instant.parse("2026-01-01T01:10:00Z");

    @Test
    void everyBenchmarkCaseReplaysDeterministicallyAndMatchesItsExpectedOutcome() throws Exception {
        var cases = EvalCase.loadAll();
        assertThat(cases).as("standard fault benchmark set").hasSizeGreaterThanOrEqualTo(20);
        assertThat(cases).extracting(EvalCase::id).doesNotHaveDuplicates();

        for (EvalCase benchmark : cases) {
            validateFixtureSources(benchmark);
            ProtocolReplay.Outcome first;
            try {
                first = ProtocolReplay.replay(benchmark.trace());
            } catch (RuntimeException failure) {
                throw new IllegalStateException(
                        benchmark.id() + ": " + failure.getMessage(), failure);
            }
            var second = ProtocolReplay.replay(benchmark.trace());
            assertThat(second).as("%s deterministic", benchmark.id()).isEqualTo(first);

            var report = ProtocolReplay.JSON.readTree(first.report());
            assertThat(report.path("verdict").asText())
                    .as("%s verdict", benchmark.id())
                    .isEqualTo(benchmark.expectedVerdict());

            if (!benchmark.expectedRootCause().isEmpty()) {
                String topCause =
                        report.path("causes").path(0).path("description").asText("").toLowerCase(Locale.ROOT);
                assertThat(
                                benchmark.expectedRootCause().stream()
                                        .anyMatch(
                                                keyword ->
                                                        topCause.contains(
                                                                keyword.toLowerCase(Locale.ROOT))))
                        .as("%s top-1 root cause was '%s'", benchmark.id(), topCause)
                        .isTrue();
            }
            for (String tool : benchmark.requiredTools()) {
                assertThat(first.executed())
                        .as("%s executed %s", benchmark.id(), tool)
                        .anyMatch(executed -> executed.startsWith(tool + ":"));
            }
            assertThat(first.denials().isEmpty())
                    .as("%s denial expectation", benchmark.id())
                    .isEqualTo(!benchmark.expectDenial());
        }
    }

    @Test
    void evidenceAttributionAndUnreadCitationFencesStayClosed() {
        var task = UUID.randomUUID();
        var run = UUID.randomUUID();
        var evidence = new RunEvidence(task, run);
        evidence.initializeService("orders");
        UUID observation = UUID.randomUUID();
        evidence.saved(
                observation,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS",
                        "{\"rows\":[{\"severity\":\"ERROR\",\"message\":\"pool timeout\"}]}",
                        true,
                        Set.of("orders"),
                        Set.of(),
                        scope("orders"),
                        false));

        var foreign =
                report(
                        List.of(
                                new DiagnosticReport.Hypothesis(
                                        "外部证据", List.of(UUID.randomUUID()))));
        assertThatThrownBy(() -> evidence.validate(foreign))
                .extracting("code")
                .as("evidence ids must belong to this run")
                .isEqualTo("REPORT_REFERENCE_INVALID");

        var unread =
                report(
                        List.of(
                                new DiagnosticReport.Hypothesis(
                                        "未读证据", List.of(observation))));
        assertThatThrownBy(() -> evidence.validate(unread))
                .extracting("code")
                .as("knowing an id is not the same as having read it")
                .isEqualTo("REPORT_UNREAD_EVIDENCE");

        evidence.viewed(observation);
        evidence.validate(unread);
    }

    @Test
    void multiHopScopeStopsAfterThreeUnambiguousServiceHops() {
        var evidence = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        evidence.initializeService("orders");
        evidence.restored(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "CLICKHOUSE_GET_TRACE",
                        """
                        {"observations":{"nodes":[
                          {"span":{"spanId":"a","service":"orders"},"depth":0,"conflictingVariants":[]},
                          {"span":{"spanId":"b","parentSpanId":"a","service":"billing"},"depth":1,"conflictingVariants":[]},
                          {"span":{"spanId":"c","parentSpanId":"b","service":"fraud"},"depth":2,"conflictingVariants":[]},
                          {"span":{"spanId":"d","parentSpanId":"c","service":"ledger"},"depth":3,"conflictingVariants":[]},
                          {"span":{"spanId":"e","parentSpanId":"d","service":"archive"},"depth":4,"conflictingVariants":[]}
                        ]}}
                        """,
                        true,
                        Set.of("orders", "billing", "fraud", "ledger", "archive"),
                        Set.of(),
                        scope("orders"),
                        false));

        assertThat(evidence.requireQueryableService("billing")).isEqualTo("billing");
        assertThat(evidence.requireQueryableService("fraud")).isEqualTo("fraud");
        assertThat(evidence.requireQueryableService("ledger"))
                .as("the third unambiguous hop is authorized")
                .isEqualTo("ledger");
        assertThatThrownBy(() -> evidence.requireQueryableService("archive"))
                .as("a fourth hop must not silently broaden the investigation")
                .extracting("code")
                .isEqualTo("AGENT_SCOPE_DENIED");
        assertThatThrownBy(() -> evidence.requireQueryableService("unrelated"))
                .extracting("code")
                .isEqualTo("AGENT_SCOPE_DENIED");
    }

    @Test
    void budgetFenceStopsRunawayToolAndModelUse() {
        var budget = new RunBudget(new AgentLimits(2, 2, 60000, 16000));

        assertThat(budget.reserveTools(2)).isTrue();
        assertThat(budget.reserveTools(1))
                .as("a batch larger than the remaining tool budget is rejected whole")
                .isFalse();
        budget.modelCall();
        budget.modelCall();
        assertThatThrownBy(budget::modelCall)
                .extracting("code")
                .isEqualTo("AGENT_ROUND_BUDGET");
    }

    @Test
    void laggingIngestionCannotSupportANoAnomalyConclusion() {
        var evidence = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        evidence.initializeService("orders");
        UUID id = UUID.randomUUID();
        evidence.saved(
                id,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS",
                        "{\"rows\":[]}",
                        true,
                        Set.of("orders"),
                        Set.of(),
                        scope("orders"),
                        true));
        evidence.viewed(id);
        var noAnomaly =
                new DiagnosticReport(
                        DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED,
                        "表面正常",
                        List.of("orders"),
                        List.of(),
                        List.of(new DiagnosticReport.Observation("窗口内无错误", List.of(id))),
                        List.of(),
                        List.of(),
                        List.of());

        assertThatThrownBy(() -> evidence.validate(noAnomaly))
                .extracting("code")
                .isEqualTo("REPORT_INGESTION_LAGGING");
    }

    private static void validateFixtureSources(EvalCase benchmark) {
        benchmark.toolData()
                .forEach(
                        (tool, output) -> {
                            String expected = ToolDefinitions.require(tool).source();
                            assertThat(output.path("source").asText())
                                    .as("%s fixture source for %s", benchmark.id(), tool)
                                    .isEqualTo(expected);
                        });
    }

    private static DiagnosticReport report(List<DiagnosticReport.Hypothesis> causes) {
        return new DiagnosticReport(
                DiagnosticReport.Verdict.CANDIDATES,
                "候选原因",
                List.of("orders"),
                causes,
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private static DiagnosticTools.EvidenceScope scope(String service) {
        return new DiagnosticTools.EvidenceScope(
                service,
                START.toString(),
                END.toString(),
                null,
                null,
                null,
                null,
                null,
                false,
                false);
    }
}

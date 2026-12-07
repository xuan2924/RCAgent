package io.rcagent.agent;

import io.rcagent.agent.tools.DiagnosticTools;
import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.*;

class RunEvidenceTest {
    @Test
    void anyTruncatedViewNeverExpandsServiceAuthorityEvenAtTheTopLevel() {
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.initializeService("orders");
        String graph = "\"nodes\":[{\"service\":\"orders\"},{\"service\":\"db\"}],\"edges\":[{\"source\":\"orders\",\"target\":\"db\"}]";
        for (String content : List.of("{\"truncated\":true,\"observations\":{" + graph + "}}",
                "{\"observations\":{\"truncated\":true," + graph + "}}",
                // The multi-signal envelope truncates the model-facing view at the top level.
                "{\"agentViewTruncated\":true,\"observations\":{" + graph + "}}")) {
            ledger.saved(UUID.randomUUID(), new DiagnosticTools.Result("CLICKHOUSE_QUERY_TOPOLOGY", content, true, Set.of("db")));
            assertThat(ledger.investigationServices()).doesNotContainKey("db");
        }
    }

    @Test
    void serviceAuthorityExpandsAtMostThreeObservedHops() {
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.initializeService("a");
        String topology = """
                {"observations":{"nodes":[{"service":"a"},{"service":"b"},{"service":"c"},{"service":"d"},{"service":"e"}],
                  "edges":[{"source":"a","target":"b"},{"source":"b","target":"c"},{"source":"c","target":"d"},{"source":"d","target":"e"}]}}
                """;
        ledger.saved(UUID.randomUUID(), new DiagnosticTools.Result("CLICKHOUSE_QUERY_TOPOLOGY", topology, true, Set.of("b")));
        assertThat(ledger.investigationServices().keySet()).containsExactlyInAnyOrder("a", "b", "c", "d");
        assertThat(ledger.investigationServices()).doesNotContainKey("e");
        ledger.requireQueryableService("d");
        assertThatThrownBy(() -> ledger.requireQueryableService("e"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("AGENT_SCOPE_DENIED");
    }

    @Test
    void downstreamTopologyExpandsFromTheQueriedAuthorizedService() {
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.initializeService("orders");
        ledger.saved(UUID.randomUUID(), new DiagnosticTools.Result("CLICKHOUSE_QUERY_TOPOLOGY",
                """
                {"observations":{"nodes":[{"service":"orders"},{"service":"payments"}],
                  "edges":[{"source":"orders","target":"payments"}]}}
                """, true, Set.of("orders", "payments")));
        assertThat(ledger.investigationServices()).containsKey("payments");
        ledger.saved(UUID.randomUUID(), new DiagnosticTools.Result("CLICKHOUSE_QUERY_TOPOLOGY",
                """
                {"observations":{"nodes":[{"service":"payments"},{"service":"db"}],
                  "edges":[{"source":"payments","target":"db"}]}}
                """, true, Set.of("payments", "db")));
        assertThat(ledger.investigationServices().keySet()).contains("db");
        assertThat(ledger.requireQueryableService("db")).isEqualTo("db");
    }

    @Test
    void savedButNeverViewedEvidenceCannotBeCited() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), evidence = UUID.randomUUID();
        var ledger = new RunEvidence(task, run);
        ledger.initializeService("orders");
        ledger.saved(evidence, new DiagnosticTools.Result("CLICKHOUSE_LOGS", "timeout", true, Set.of("orders")));
        var report = new DiagnosticReport(DiagnosticReport.Verdict.CANDIDATES, "candidate", List.of("orders"),
                List.of(new DiagnosticReport.Hypothesis("pool", List.of(evidence))), List.of(),
                List.of(), List.of(), List.of());
        assertThatThrownBy(() -> ledger.validate(report))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("REPORT_UNREAD_EVIDENCE");
        ledger.viewed(evidence);
        assertThatCode(() -> ledger.validate(report)).doesNotThrowAnyException();
    }

    @Test
    void unknownAndDiscoveryOnlySourcesCannotSatisfyTheObservationQueryRequirement() {
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "FUTURE_TOOL", "not classified", true, Set.of("orders")));
        assertThat(ledger.hasCurrentRunObservationQuery()).isFalse();
        ledger.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LIST_METRICS", "{\"metrics\":[{\"name\":\"cpu\"}]}", false, Set.of()));
        assertThat(ledger.hasCurrentRunObservationQuery()).isFalse();
    }

    @Test
    void candidateReferenceMatrixSeparatesSourcePresenceAndRunOwnership() {
        for (String source : List.of("CLICKHOUSE_LOGS", "CLICKHOUSE_QUERY_METRICS", "KNOWLEDGE")) {
            for (boolean nonempty : List.of(false, true)) {
                UUID task = UUID.randomUUID(), id = UUID.randomUUID();
                var owner = new RunEvidence(task, UUID.randomUUID());
                var another = new RunEvidence(task, UUID.randomUUID());
                var material = new DiagnosticTools.Result(source, nonempty ? "sample" : "[]", nonempty, Set.of("orders"));
                owner.saved(id, material);
                owner.viewed(id);
                another.saved(UUID.randomUUID(), material);
                var report = new DiagnosticReport(DiagnosticReport.Verdict.CANDIDATES, "candidate", List.of("orders"),
                        List.of(new DiagnosticReport.Hypothesis("possible cause", List.of(id))), List.of(),
                        List.of("coverage unknown"), List.of(), List.of());
                assertThatThrownBy(() -> another.validate(report)).as("foreign %s nonempty=%s", source, nonempty)
                        .extracting("code").isEqualTo("REPORT_REFERENCE_INVALID");
                if (nonempty && !source.equals("KNOWLEDGE")) {
                    assertThatCode(() -> owner.validate(report)).doesNotThrowAnyException();
                } else {
                    assertThatThrownBy(() -> owner.validate(report)).as("owned %s nonempty=%s", source, nonempty)
                            .extracting("code").isEqualTo("REPORT_SUPPORT_MISSING");
                }
            }
        }
    }

    @Test
    void knowledgeOnlyReportsCannotConcludeCandidatesOrNoAnomalyObserved() {
        UUID knowledge = UUID.randomUUID();
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.saved(knowledge, new DiagnosticTools.Result("KNOWLEDGE",
                "{\"mode\":\"KEYWORD\",\"matches\":[{\"title\":\"历史手册\"}]}", false, Set.of()));
        ledger.viewed(knowledge);
        assertThat(ledger.hasCurrentRunObservationQuery()).isFalse();

        var candidates = new DiagnosticReport(DiagnosticReport.Verdict.CANDIDATES, "历史案例",
                List.of(), List.of(new DiagnosticReport.Hypothesis("手册提示连接池问题", List.of(knowledge))),
                List.of(), List.of("覆盖未知"), List.of(), List.of());
        assertThatThrownBy(() -> ledger.validate(candidates))
                .extracting("code").isEqualTo("REPORT_SUPPORT_MISSING");

        var noAnomaly = new DiagnosticReport(DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED, "手册正常",
                List.of(), List.of(),
                List.of(new DiagnosticReport.Observation("历史手册没有异常描述", List.of(knowledge))),
                List.of(), List.of(), List.of());
        assertThatThrownBy(() -> ledger.validate(noAnomaly))
                .extracting("code").isEqualTo("REPORT_SUPPORT_MISSING");

    }

    @Test
    void insufficientEvidenceMayCiteKnowledgeReferencesWithoutPromotingThemToObservations() {
        UUID knowledge = UUID.randomUUID();
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.saved(knowledge, new DiagnosticTools.Result("KNOWLEDGE",
                "{\"mode\":\"KEYWORD\",\"matches\":[{\"title\":\"历史手册\"}]}", false, Set.of()));
        ledger.viewed(knowledge);

        var insufficient = new DiagnosticReport(DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE, "只能参考历史",
                List.of(), List.of(),
                List.of(new DiagnosticReport.Observation("历史手册仅供参考", List.of(knowledge))),
                List.of("没有当前观测"), List.of(), List.of());
        assertThatCode(() -> ledger.validate(insufficient)).doesNotThrowAnyException();
    }

    @Test
    void savedEvidenceIsUsableButAnotherLeaseAttemptIsNot() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), evidence = UUID.randomUUID();
        var ledger = new RunEvidence(task, run);
        ledger.saved(
                evidence,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS", "observed timeout", true, Set.of("orders")));
        ledger.viewed(evidence);
        var report =
                new DiagnosticReport(
                        DiagnosticReport.Verdict.CANDIDATES,
                        "需要继续检查",
                        List.of("orders"),
                        List.of(new DiagnosticReport.Hypothesis("候选压力", List.of(evidence))),
                        List.of(),
                        List.of("覆盖未知"),
                        List.of(),
                        List.of());
        assertThatCode(() -> ledger.validate(report)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ledger.requireOwner(task, UUID.randomUUID()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("EVIDENCE_RUN_MISMATCH");
        var otherRun = new RunEvidence(task, UUID.randomUUID());
        otherRun.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS", "another query", true, Set.of("orders")));
        assertThatThrownBy(() -> otherRun.validate(report))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_REFERENCE_INVALID");
        assertThatThrownBy(() -> ledger.snapshot().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void oneForeignEvidenceIdInAnyReferenceListRejectsTheWholeReport() {
        UUID owned = UUID.randomUUID(), foreign = UUID.randomUUID();
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.initializeService("orders");
        ledger.saved(
                owned,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS", "observed timeout", true, Set.of("orders")));
        ledger.viewed(owned);
        var mixed = List.of(owned, foreign);
        var reports =
                List.of(
                        new DiagnosticReport(
                                DiagnosticReport.Verdict.CANDIDATES,
                                "混合引用",
                                List.of("orders"),
                                List.of(new DiagnosticReport.Hypothesis("候选", mixed)),
                                List.of(),
                                List.of("覆盖未知"),
                                List.of(),
                                List.of()),
                        new DiagnosticReport(
                                DiagnosticReport.Verdict.CANDIDATES,
                                "混合引用",
                                List.of("orders"),
                                List.of(new DiagnosticReport.Hypothesis("候选", List.of(owned))),
                                List.of(new DiagnosticReport.Observation("观测", mixed)),
                                List.of("覆盖未知"),
                                List.of(),
                                List.of()),
                        new DiagnosticReport(
                                DiagnosticReport.Verdict.CANDIDATES,
                                "混合引用",
                                List.of("orders"),
                                List.of(new DiagnosticReport.Hypothesis("候选", List.of(owned))),
                                List.of(),
                                List.of("覆盖未知"),
                                List.of(),
                                List.of(),
                                List.of(new DiagnosticReport.SuspectedSource("orders", mixed)),
                                List.of()),
                        new DiagnosticReport(
                                DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                                "混合引用",
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of("数据缺失"),
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of(
                                        new DiagnosticReport.RelatedTrace(
                                                "0123456789abcdef0123456789abcdef", mixed))));
        for (var report : reports)
            assertThatThrownBy(() -> ledger.validate(report))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("REPORT_REFERENCE_INVALID"));
    }

    @Test
    void noAnomalyVerdictCannotRelyOnEvidenceFromAnIngestionLaggingWindow() {
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        UUID lagging = UUID.randomUUID(), caughtUp = UUID.randomUUID();
        ledger.saved(lagging, new DiagnosticTools.Result("CLICKHOUSE_LOGS", "{\"rows\":[]}", true, Set.of("orders"), Set.of(), null, true));
        ledger.saved(caughtUp, new DiagnosticTools.Result("CLICKHOUSE_LOGS", "{\"rows\":[]}", true, Set.of("orders"), Set.of(), null, false));
        ledger.viewed(lagging);
        ledger.viewed(caughtUp);
        java.util.function.Function<UUID, DiagnosticReport> normal = id -> new DiagnosticReport(DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED,
                "窗口正常", List.of("orders"), List.of(), List.of(new DiagnosticReport.Observation("无报错", List.of(id))),
                List.of(), List.of(), List.of());
        assertThatThrownBy(() -> ledger.validate(normal.apply(lagging)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("REPORT_INGESTION_LAGGING");
        assertThatCode(() -> ledger.validate(normal.apply(caughtUp))).doesNotThrowAnyException();
    }
}

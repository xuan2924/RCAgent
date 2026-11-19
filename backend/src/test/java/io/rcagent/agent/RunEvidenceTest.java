package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.*;

class RunEvidenceTest {
    @Test
    void clippedTopologyNeverExpandsServiceAuthority() {
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.initializeService("orders");
        String graph = "\"nodes\":[{\"service\":\"orders\"},{\"service\":\"db\"}],\"edges\":[{\"source\":\"orders\",\"target\":\"db\"}]";
        for (String content : List.of("{\"truncated\":true,\"observations\":{" + graph + "}}",
                "{\"observations\":{\"truncated\":true," + graph + "}}")) {
            ledger.saved(UUID.randomUUID(), new DiagnosticTools.Result("CLICKHOUSE_QUERY_TOPOLOGY", content, true, Set.of("db")));
            assertThat(ledger.investigationServices()).doesNotContainKey("db");
        }
        // Display excerpt truncation (agentViewTruncated) still allows unambiguous retained edges to expand scope.
        String excerpted = "{\"agentViewTruncated\":true,\"observations\":{" + graph + "}}";
        ledger.saved(UUID.randomUUID(), new DiagnosticTools.Result("CLICKHOUSE_QUERY_TOPOLOGY", excerpted, true, Set.of("db")));
        assertThat(ledger.investigationServices()).containsKey("db");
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
    void rolesCanShareSavedEvidenceButNotAnotherLeaseAttempt() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID(), evidence = UUID.randomUUID();
        var ledger = new RunEvidence(task, run);
        ledger.saved(
                evidence,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS", "observed timeout", true, Set.of("orders")));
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
}

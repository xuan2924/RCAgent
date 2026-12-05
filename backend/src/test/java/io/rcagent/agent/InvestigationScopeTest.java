package io.rcagent.agent;

import io.rcagent.agent.tools.DiagnosticTools;
import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class InvestigationScopeTest {
    @Test
    void onlyUnambiguousConnectedSpansGrantScopeNotResultServices() {
        var evidence = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        evidence.initializeService("orders");
        UUID id = UUID.randomUUID();
        evidence.saved(
                id,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_GET_TRACE",
                        """
            {"observations":{"nodes":[
              {"span":{"spanId":"a","service":"orders"},"depth":0,"conflictingVariants":[]},
              {"span":{"spanId":"b","parentSpanId":"a","service":"db"},"depth":1,"conflictingVariants":[]},
              {"span":{"spanId":"c","parentSpanId":"b","service":"cache"},"depth":2,"conflictingVariants":[]},
              {"span":{"spanId":"d","service":"isolated"},"depth":0,"conflictingVariants":[]}
            ]}}
            """,
                        true,
                        Set.of("orders", "db", "cache", "isolated")));
        assertThat(evidence.requireQueryableService(null)).isEqualTo("orders");
        assertThat(evidence.requireQueryableService("db")).isEqualTo("db");
        assertThat(evidence.investigationServices()).containsEntry("cache", id);
        for (String denied : List.of("isolated", "../db")) {
            assertThatThrownBy(() -> evidence.requireQueryableService(denied))
                    .extracting("code")
                    .isEqualTo("AGENT_SCOPE_DENIED");
        }
    }

    @Test
    void traceContainingAnyConflictingSpanCannotExpandScopeAtAll() {
        var evidence = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        evidence.initializeService("orders");
        evidence.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "CLICKHOUSE_GET_TRACE",
                        """
            {"observations":{"nodes":[
              {"span":{"spanId":"a","service":"orders"},"depth":0,"conflictingVariants":[]},
              {"span":{"spanId":"b","parentSpanId":"a","service":"db"},"depth":1,"conflictingVariants":[]},
              {"span":{"spanId":"e","parentSpanId":"a","service":"ambiguous"},"depth":0,
               "conflictingVariants":[{"service":"evil"}]},
              {"span":{"spanId":"f","parentSpanId":"e","service":"behindConflict"},"depth":0,"conflictingVariants":[]}
            ]}}
            """,
                        true,
                        Set.of("orders", "db", "evil", "ambiguous", "behindConflict")));
        assertThat(evidence.investigationServices()).containsOnlyKeys("orders");
        for (String denied : List.of("db", "evil", "ambiguous", "behindConflict")) {
            assertThatThrownBy(() -> evidence.requireQueryableService(denied))
                    .extracting("code")
                    .isEqualTo("AGENT_SCOPE_DENIED");
        }
    }

    @Test
    void conflictingTopologySpansCannotExpandScope() {
        var evidence = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        evidence.initializeService("orders");
        String content =
                """
            {"observations":{"nodes":[{"service":"orders","conflictingSpans":0},{"service":"db","conflictingSpans":1}],
              "edges":[{"source":"orders","target":"db"}]}}
            """;
        evidence.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result("CLICKHOUSE_QUERY_TOPOLOGY", content, true, Set.of()));
        assertThat(evidence.investigationServices()).containsOnlyKeys("orders");
    }

    @Test
    void topologyEdgesAllowUpstreamButIsolatedConflictNodesAndOtherSourcesCannotGrantScope() {
        var evidence = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        evidence.initializeService("orders");
        String content =
                """
            {"observations":{"nodes":[{"service":"orders"},{"service":"gateway"},{"service":"conflictOnly"}],
              "edges":[{"source":"gateway","target":"orders"}]}}
            """;
        evidence.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result("KNOWLEDGE", content, false, Set.of("gateway")));
        assertThat(evidence.investigationServices()).containsOnlyKeys("orders");
        evidence.saved(
                UUID.randomUUID(),
                new DiagnosticTools.Result(
                        "CLICKHOUSE_QUERY_TOPOLOGY", content, true, Set.of("conflictOnly")));
        assertThat(evidence.investigationServices()).containsOnlyKeys("orders", "gateway");
    }

    @Test
    void serviceBudgetRetainsRoot() {
        var evidence = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        evidence.initializeService("orders");
        for (int i = 0; i < 30; i++) {
            String content =
                    "{\"observations\":{\"nodes\":[{\"service\":\"orders\"},{\"service\":\"s"
                            + i
                            + "\"}],\"edges\":[{\"source\":\"orders\",\"target\":\"s"
                            + i
                            + "\"}]}}";
            evidence.saved(
                    UUID.randomUUID(),
                    new DiagnosticTools.Result(
                            "CLICKHOUSE_QUERY_TOPOLOGY", content, true, Set.of()));
        }
        assertThat(evidence.investigationServices()).hasSize(20).containsKey("orders");
    }
}

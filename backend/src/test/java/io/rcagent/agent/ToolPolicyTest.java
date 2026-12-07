package io.rcagent.agent;

import io.rcagent.agent.tools.ToolDefinitions;
import io.rcagent.agent.tools.ToolPolicy;
import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class ToolPolicyTest {
    @Test
    void registeredToolDefaultsAreAutomaticOrDeniedAndCannotExpandCapabilities() {
        var policy = ToolPolicy.defaults();
        assertThat(policy.tools().keySet())
                .containsExactlyInAnyOrder(
                        "query_logs",
                        "query_metrics",
                        "aggregate_log_patterns",
                        "compare_metric_baseline",
                        "query_histogram_quantiles",
                        "list_metrics",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "query_change_events",
                        "search_knowledge",
                        "read_attachment",
                        "list_attachments",
                        "read_evidence")
                .doesNotContain("submit_report");
        for (String tool :
                List.of(
                        "query_logs",
                        "query_metrics",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "search_knowledge",
                        "read_evidence",
                        "read_attachment"))
            assertThat(policy.decision(tool)).isEqualTo(ToolPolicy.Decision.AUTO);
        assertThat(policy.decision("future_tool")).isEqualTo(ToolPolicy.Decision.DENY);
        assertThatThrownBy(
                        () -> new ToolPolicy(Map.of("future_tool", ToolPolicy.Decision.AUTO)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void effectiveToolsExposeKnowledgeReferenceAndApplyDenyPolicy() {
        var policy = ToolPolicy.defaults();
        assertThat(ToolDefinitions.effectiveTools(policy))
                .containsExactlyInAnyOrder(
                        "read_evidence",
                        "read_attachment",
                        "list_attachments",
                        "query_logs",
                        "aggregate_log_patterns",
                        "list_metrics",
                        "query_metrics",
                        "query_histogram_quantiles",
                        "compare_metric_baseline",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "query_change_events",
                        "search_knowledge",
                        "submit_report");
        assertThat(ToolDefinitions.require("search_knowledge").evidenceKind())
                .isEqualTo(ToolDefinitions.EvidenceKind.REFERENCE);
        assertThat(ToolDefinitions.effectiveTools(
                        new ToolPolicy(Map.of("search_knowledge", ToolPolicy.Decision.DENY))))
                .doesNotContain("search_knowledge");
        assertThat(
                        ToolDefinitions.effectiveTools(
                                new ToolPolicy(
                                        Map.of(
                                                "read_attachment", ToolPolicy.Decision.DENY,
                                                "query_logs", ToolPolicy.Decision.DENY))))
                .doesNotContain("read_attachment", "query_logs");
        assertThat(ToolDefinitions.effectiveTools(
                        new ToolPolicy(Map.of("submit_report", ToolPolicy.Decision.DENY))))
                .as("the report protocol is runtime-internal and cannot be denied by policy")
                .contains("submit_report");
        assertThat(new ToolPolicy(Map.of("submit_report", ToolPolicy.Decision.AUTO)).tools())
                .as("submit_report is not user-configurable")
                .doesNotContainKey("submit_report");
    }
}

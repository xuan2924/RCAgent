package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class ToolPolicyTest {
    @Test
    void registeredToolDefaultsPreservePermissionsAndWorkspaceConfirmation() {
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
                        "search_knowledge",
                        "workspace",
                        "read_evidence",
                        "delegate_roles");
        for (String tool :
                List.of(
                        "query_logs",
                        "query_metrics",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "search_knowledge",
                        "read_evidence",
                        "delegate_roles"))
            assertThat(policy.decision(tool)).isEqualTo(ToolPolicy.Decision.AUTO);
        assertThat(policy.decision("workspace")).isEqualTo(ToolPolicy.Decision.DENY);
        assertThat(policy.decision("future_tool")).isEqualTo(ToolPolicy.Decision.DENY);
        assertThat(
                        new ToolPolicy(Map.of("workspace", ToolPolicy.Decision.AUTO), 120)
                                .decision("workspace"))
                .isEqualTo(ToolPolicy.Decision.AUTO);
        assertThatThrownBy(
                        () -> new ToolPolicy(Map.of("future_tool", ToolPolicy.Decision.AUTO), 120))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void
            roleConfigurationIncludesExplicitSideEffectCapabilityButNeverDelegationOrLocalEvidenceAccess() {
        var tools =
                Set.of(
                        "query_logs",
                        "query_metrics",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "search_knowledge",
                        "workspace");
        assertThat(new RoleSettings("bounded role", tools, AgentLimits.defaults()).tools())
                .isEqualTo(tools);
        for (String tool : List.of("read_evidence", "delegate_roles", "future_tool"))
            assertThatThrownBy(
                            () ->
                                    new RoleSettings(
                                            "bounded role", Set.of(tool), AgentLimits.defaults()))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThat(RoleSettings.defaults().get(DiagnosticRole.LOGS).tools())
                .containsExactlyInAnyOrder("query_logs", "aggregate_log_patterns");
        assertThat(RoleSettings.defaults().get(DiagnosticRole.METRICS).tools())
                .containsExactlyInAnyOrder(
                        "list_metrics",
                        "query_metrics",
                        "compare_metric_baseline",
                        "query_histogram_quantiles");
        assertThat(RoleSettings.defaults().get(DiagnosticRole.TRACES).tools())
                .containsExactlyInAnyOrder("search_traces", "get_trace", "query_topology");
    }
}

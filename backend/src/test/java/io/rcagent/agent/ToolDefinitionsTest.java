package io.rcagent.agent;

import io.rcagent.agent.tools.ToolDefinitions;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Per-tool runtime metadata lives in the closed catalog, not in branching runtime sets. */
class ToolDefinitionsTest {
    @Test
    void serviceScopedAndRecoverableMetadataStayWithEachTool() {
        for (String tool :
                java.util.List.of(
                        "query_logs",
                        "aggregate_log_patterns",
                        "query_metrics",
                        "list_metrics",
                        "compare_metric_baseline",
                        "query_histogram_quantiles",
                        // BFS-authorized services may be drilled down after the first hop.
                        "search_traces",
                        "query_topology",
                        "query_change_events"))
            assertThat(ToolDefinitions.require(tool).serviceScoped()).as(tool).isTrue();
        for (String tool :
                java.util.List.of(
                        "get_trace",
                        "search_knowledge",
                        "read_evidence",
                        "read_attachment",
                        "list_attachments",
                        "submit_report"))
            assertThat(ToolDefinitions.require(tool).serviceScoped()).as(tool).isFalse();

        for (String tool :
                java.util.List.of(
                        "query_logs",
                        "aggregate_log_patterns",
                        "query_metrics",
                        "compare_metric_baseline",
                        "query_histogram_quantiles",
                        "list_metrics",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "query_change_events",
                        "search_knowledge",
                        "read_evidence",
                        "read_attachment",
                        "list_attachments"))
            assertThat(ToolDefinitions.require(tool).recoverable()).as(tool).isTrue();
        assertThat(ToolDefinitions.require("submit_report").recoverable())
                .as("the terminal report is not a recoverable query failure")
                .isFalse();
    }
}

package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.ToolPolicy;
import io.rcagent.agent.tools.ReadOnlyGuardrail;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

/** Stateless guardrail contract: reject before dispatch, never touch persistence. */
class ReadOnlyGuardrailTest {
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    final ObjectMapper json = new ObjectMapper();
    final TaskView scope =
            new TaskView(
                    task,
                    "timeout",
                    "orders",
                    Instant.parse("2026-01-01T00:00:00Z"),
                    Instant.parse("2026-01-01T02:00:00Z"),
                    "RUNNING",
                    "admin",
                    Instant.EPOCH,
                    null);

    void check(String name, String args) {
        new ReadOnlyGuardrail(ToolPolicy.defaults())
                .authorize(scope, run, new DiagnosticModel.Call("c", name, args), () -> {});
    }

    String rejection(String name, String args) {
        Throwable thrown = catchThrowable(() -> check(name, args));
        assertThat(thrown).as("%s %s", name, args).isInstanceOf(BusinessException.class);
        return ((BusinessException) thrown).code();
    }

    @Test
    void rejectsAnyObservationQueryWindowLongerThanOneHour() {
        for (String tool :
                List.of(
                        "query_logs",
                        "aggregate_log_patterns",
                        "query_metrics",
                        "compare_metric_baseline",
                        "query_histogram_quantiles",
                        "search_traces",
                        "get_trace",
                        "query_topology"))
            assertThat(rejection(tool, "{}")).isEqualTo("TOOL_GUARDRAIL_DENIED");
        assertThat(rejection("query_logs", "{\"end\":\"2026-01-01T02:01:00Z\"}"))
                .isEqualTo("AGENT_TOOL_INVALID");
    }

    @Test
    void rejectsDeepPaginationBeyondOneThousand() {
        String bounded = "\"end\":\"2026-01-01T01:00:00Z\"";
        assertThat(rejection("query_logs", "{" + bounded + ",\"offset\":1001}"))
                .isEqualTo("TOOL_GUARDRAIL_DENIED");
        assertThatCode(() -> check("query_logs", "{" + bounded + ",\"offset\":1000}"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsPatternScansWithoutExplicitWarningOrErrorSeverity() {
        String bounded = "\"end\":\"2026-01-01T01:00:00Z\"";
        for (String args :
                List.of(
                        "{" + bounded + "}",
                        "{" + bounded + ",\"severity\":\"INFO\"}",
                        "{" + bounded + ",\"severity\":\"DEBUG\"}"))
            assertThat(rejection("aggregate_log_patterns", args))
                    .isEqualTo("TOOL_GUARDRAIL_DENIED");
        for (String severity : List.of("warn", "ERROR", "Fatal"))
            assertThatCode(
                            () ->
                                    check(
                                            "aggregate_log_patterns",
                                            "{" + bounded + ",\"severity\":\"" + severity + "\"}"))
                    .doesNotThrowAnyException();
    }

    @Test
    void allowsBoundedReadOnlyQueriesAndNonWindowTools() {
        String bounded = "\"end\":\"2026-01-01T01:00:00Z\"";
        for (String tool :
                List.of(
                        "query_logs",
                        "query_metrics",
                        "compare_metric_baseline",
                        "query_histogram_quantiles",
                        "search_traces",
                        "get_trace",
                        "query_topology"))
            assertThatCode(() -> check(tool, "{" + bounded + "}")).doesNotThrowAnyException();
        for (String tool : List.of("list_metrics", "read_evidence", "read_attachment", "search_knowledge"))
            assertThatCode(() -> check(tool, "{}")).doesNotThrowAnyException();
    }

    @Test
    void policyDenyStillWinsAndInvalidParametersStayRecoverable() {
        var guardrail =
                new ReadOnlyGuardrail(
                        new ToolPolicy(Map.of("query_logs", ToolPolicy.Decision.DENY)));
        assertThatThrownBy(
                        () ->
                                guardrail.authorize(
                                        scope,
                                        run,
                                        new DiagnosticModel.Call("c", "query_logs", "{}"),
                                        () -> {}))
                .extracting("code")
                .isEqualTo("AGENT_TOOL_DENIED");
        assertThat(rejection("query_logs", "{")).isEqualTo("AGENT_TOOL_INVALID");
        assertThat(rejection("query_metrics", "{\"end\":\"2025-01-01T00:00:00Z\"}"))
                .isEqualTo("AGENT_TOOL_INVALID");
    }

    @Test
    void failsClosedWhenTheLeaseCheckFails() {
        assertThatThrownBy(
                        () ->
                                new ReadOnlyGuardrail(ToolPolicy.defaults())
                                        .authorize(
                                                scope,
                                                run,
                                                new DiagnosticModel.Call("c", "query_logs", "{}"),
                                                () -> {
                                                    throw new BusinessException(
                                                            "LEASE_LOST",
                                                            "inactive",
                                                            org.springframework.http.HttpStatus
                                                                    .CONFLICT);
                                                }))
                .extracting("code")
                .isEqualTo("LEASE_LOST");
    }
}

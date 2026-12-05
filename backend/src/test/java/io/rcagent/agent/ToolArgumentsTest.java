package io.rcagent.agent;

import io.rcagent.agent.tools.ToolArguments;
import io.rcagent.agent.tools.ObservationWindow;
import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

/** Jakarta-validated typed tool arguments replace per-adapter JSON field checks. */
class ToolArgumentsTest {
    private final TaskView task =
            new TaskView(
                    UUID.randomUUID(),
                    "symptom",
                    "orders",
                    Instant.parse("2026-01-01T00:00:00Z"),
                    Instant.parse("2026-01-01T01:00:00Z"),
                    "RUNNING",
                    "admin",
                    Instant.EPOCH,
                    null);

    @Test
    void bindsValidArgumentsAndRejectsUnknownFields() {
        var logs =
                ToolArguments.bind(
                        "query_logs",
                        "{\"service\":\"orders\",\"offset\":0,\"start\":\"2026-01-01T00:10:00Z\"}",
                        ToolArguments.QueryLogs.class);
        assertThat(logs.service()).isEqualTo("orders");
        assertThat(logs.offset()).isZero();

        assertThatThrownBy(
                        () ->
                                ToolArguments.bind(
                                        "query_logs",
                                        "{\"path\":\"/etc/passwd\"}",
                                        ToolArguments.QueryLogs.class))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("AGENT_TOOL_INVALID"));
    }

    @Test
    void rejectsWrongScalarTypesInsteadOfCoercingThem() {
        assertThatThrownBy(
                        () ->
                                ToolArguments.bind(
                                        "query_logs", "{\"offset\":\"5\"}", ToolArguments.QueryLogs.class))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                ToolArguments.bind(
                                        "read_attachment",
                                        "{\"filename\":5}",
                                        ToolArguments.Attachment.class))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void appliesJakartaBoundsToMetricsAndPagination() {
        assertThatThrownBy(
                        () ->
                                ToolArguments.bind(
                                        "query_metrics",
                                        "{\"name\":\"\",\"kind\":\"GAUGE\"}",
                                        ToolArguments.Metrics.class))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                ToolArguments.bind(
                                        "query_metrics",
                                        "{\"name\":\"pool\",\"kind\":\"RATE\"}",
                                        ToolArguments.Metrics.class))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                ToolArguments.bind(
                                        "query_logs", "{\"offset\":-1}", ToolArguments.QueryLogs.class))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void guardrailBindingIgnoresToolSpecificRequiredFieldsButKeepsPolicyBounds() {
        var arguments = ToolArguments.bindGuardrail("{\"end\":\"2026-01-01T00:30:00Z\"}");
        assertThat(arguments.end()).isEqualTo("2026-01-01T00:30:00Z");
        assertThat(ObservationWindow.resolve(task, arguments.start(), arguments.end()).broad())
                .isFalse();
        assertThatThrownBy(() -> ToolArguments.bindGuardrail("{\"offset\":\"x\"}"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ToolArguments.bindGuardrail("{"))
                .isInstanceOf(BusinessException.class);
    }
}

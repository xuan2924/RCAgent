package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.DiagnosticToolDispatcher;
import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class DiagnosticToolDispatcherTest {
    private final TaskView task =
            new TaskView(
                    UUID.randomUUID(),
                    "timeout",
                    "orders",
                    Instant.EPOCH,
                    Instant.EPOCH.plusSeconds(60),
                    "RUNNING",
                    "admin",
                    Instant.EPOCH,
                    null);

    private DiagnosticTools adapter(String source) {
        return (task, call, active) -> {
            active.run();
            return new DiagnosticTools.Result(source, call.name(), false, Set.of());
        };
    }

    @Test
    void everyExternalToolHasOneExplicitDispatchDestination() {
        var dispatcher =
                new DiagnosticToolDispatcher(
                        adapter("logs"),
                        adapter("observations"),
                        adapter("changes"),
                        adapter("knowledge"),
                        adapter("attachments"));
        var destinations =
                Map.of(
                        "query_logs",
                        "logs",
                        "query_metrics",
                        "observations",
                        "search_traces",
                        "observations",
                        "get_trace",
                        "observations",
                        "query_topology",
                        "observations",
                        "query_change_events",
                        "changes",
                        "search_knowledge",
                        "knowledge",
                        "read_attachment",
                        "attachments",
                        "list_attachments",
                        "attachments");
        destinations.forEach(
                (tool, destination) ->
                        assertThat(
                                        dispatcher
                                                .execute(
                                                        task,
                                                        new DiagnosticModel.Call(
                                                                "call", tool, "{}"),
                                                        () -> {})
                                                .source())
                                .isEqualTo(destination));
    }

    @Test
    void unknownAndRuntimeLocalToolsCannotFallThroughToAnAdapter() {
        DiagnosticTools forbidden =
                (task, call, active) -> {
                    throw new AssertionError("Must not dispatch");
                };
        var dispatcher =
                new DiagnosticToolDispatcher(forbidden, forbidden, forbidden, forbidden);
        for (String tool : List.of("future_tool", "read_evidence"))
            assertThatThrownBy(
                            () ->
                                    dispatcher.execute(
                                            task,
                                            new DiagnosticModel.Call("call", tool, "{}"),
                                            () -> {}))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo("AGENT_TOOL_DENIED");
    }
}

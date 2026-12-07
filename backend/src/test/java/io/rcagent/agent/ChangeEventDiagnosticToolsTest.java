package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.ChangeEventDiagnosticTools;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.changes.ChangeEvent;
import io.rcagent.telemetry.changes.ChangeEventStore;
import io.rcagent.telemetry.changes.ChangeType;
import io.rcagent.telemetry.read.ReadBulkheads;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class ChangeEventDiagnosticToolsTest {
    private final ChangeEventStore changes = mock(ChangeEventStore.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final ChangeEventDiagnosticTools tools =
            new ChangeEventDiagnosticTools(changes, new ReadBulkheads(), json);
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");
    private final Instant end = start.plusSeconds(60);
    private final TaskView task =
            new TaskView(UUID.randomUUID(), "timeout", "orders", start, end, "RUNNING", "admin", start, null);

    @Test
    void changeEventsAreBoundedObservationsWithRedactedMetadata() throws Exception {
        when(changes.query(eq("orders"), eq(start), eq(end), eq(ChangeType.DEPLOY), eq(21), eq(0)))
                .thenReturn(List.of(new ChangeEvent(UUID.randomUUID(), "orders", "prod", ChangeType.DEPLOY,
                        "发布 v42", "password=super-secret rolled out", "v41", "v42", "deployer", "argocd",
                        start.plusSeconds(5), Map.of("token", "api-token-value", "note", "kubectl rollout"))));
        var result = tools.execute(task,
                new DiagnosticModel.Call("c", "query_change_events", "{\"changeType\":\"DEPLOY\"}"), () -> {});
        assertThat(result.source()).isEqualTo("CHANGE_EVENTS");
        assertThat(result.hasObservations()).isTrue();
        assertThat(result.services()).containsExactly("orders");
        assertThat(result.content())
                .contains("发布 v42", "argocd", "\"state\":\"READY\"")
                .doesNotContain("super-secret", "api-token-value");
        var body = json.readTree(result.content());
        assertThat(body.at("/events/0/metadata/token").asText()).isEqualTo("[REDACTED]");
    }

    @Test
    void emptyChangeWindowIsNotHealthAndStaysNoData() throws Exception {
        when(changes.query(any(), any(), any(), any(), anyInt(), anyInt())).thenReturn(List.of());
        var result = tools.execute(task,
                new DiagnosticModel.Call("c", "query_change_events", "{}"), () -> {});
        assertThat(result.hasObservations()).isFalse();
        assertThat(result.services()).isEmpty();
        assertThat(json.readTree(result.content()).path("state").asText()).isEqualTo("NO_DATA");
        assertThat(result.content()).contains("空结果不代表没有变更");
    }

    @Test
    void unknownChangeTypeAndDirectServiceOverrideAreRejectedBeforeQuerying() {
        for (String arguments : List.of("{\"changeType\":\"ROLLBACK\"}", "{\"service\":\"payments\"}"))
            assertThatThrownBy(() -> tools.execute(task,
                            new DiagnosticModel.Call("c", "query_change_events", arguments), () -> {}))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo("AGENT_TOOL_INVALID");
        verifyNoInteractions(changes);
    }
}

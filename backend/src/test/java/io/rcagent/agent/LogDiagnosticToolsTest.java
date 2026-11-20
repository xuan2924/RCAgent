package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.*;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.*;

class LogDiagnosticToolsTest {
    private final LogQueries logs = mock(LogQueries.class);
    private final ReadinessChecks readiness = mock(ReadinessChecks.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final LogDiagnosticTools tools = new LogDiagnosticTools(logs, readiness, json);
    private final TaskView task =
            new TaskView(
                    UUID.randomUUID(),
                    "timeout",
                    "orders",
                    Instant.parse("2026-01-01T00:00:00.000001Z"),
                    Instant.parse("2026-01-01T00:01:00.999999Z"),
                    "RUNNING",
                    "admin",
                    Instant.EPOCH,
                    null);

    @Test
    void redactsRecognizableCredentialsBeforeEvidenceCanReachModelOrPersistence() throws Exception {
        var target =
                new DataReadiness.Target(
                        "orders",
                        Instant.parse("2026-01-01T00:00:00.001Z"),
                        Instant.parse("2026-01-01T00:01:00.999Z"),
                        Set.of(DataReadiness.Signal.LOGS),
                        null);
        when(readiness.await(any(), any(), any()))
                .thenReturn(
                        new DataReadiness.Result(
                                DataReadiness.State.OBSERVATIONS_AVAILABLE,
                                target,
                                1,
                                0,
                                Map.of(
                                        DataReadiness.Signal.LOGS,
                                        DataReadiness.Availability.OBSERVED)));
        var entry =
                new LogEntry(
                        UUID.randomUUID(),
                        target.start(),
                        "orders",
                        "instance1",
                        "ERROR",
                        "Authorization: Bearer test-credential password=another-secret"
                            + " api_key=third-secret trace_id=0123456789abcdef0123456789abcdef "
                                + json.writeValueAsString(
                                        Map.of("password", "prefix\"credential-tail\\suffix")),
                        "0123456789abcdef0123456789abcdef",
                        null);
        when(logs.query(any()))
                .thenReturn(new LogQueries.Page(List.of(entry), false, null, "READY"));
        var result =
                tools.execute(task, new DiagnosticModel.Call("id", "query_logs", "{}"), () -> {});
        assertThat(result.content())
                .doesNotContain(
                        "test-credential",
                        "another-secret",
                        "third-secret",
                        "prefix",
                        "credential-tail",
                        "suffix")
                .contains("[REDACTED]", "0123456789abcdef0123456789abcdef");
        assertThat(json.readTree(result.content()).get("rows").size()).isEqualTo(1);
    }

    @Test
    void logQueryReadinessAndNavigationUseTheRequestedSubwindow() throws Exception {
        var start = task.start().plusSeconds(5).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var end = start.plusSeconds(10);
        var target = new DataReadiness.Target(task.service(),start,end,Set.of(DataReadiness.Signal.LOGS),null);
        when(readiness.await(eq(target),any(),any())).thenReturn(new DataReadiness.Result(DataReadiness.State.INSUFFICIENT_DATA,target,1,0,Map.of()));
        when(logs.query(any())).thenReturn(new LogQueries.Page(List.of(),false,null,"NO_DATA"));
        var args = json.writeValueAsString(Map.of("start",start.toString(),"end",end.toString()));
        var result = tools.execute(task,new DiagnosticModel.Call("id","query_logs",args),() -> {});
        verify(logs).query(argThat(q -> start.equals(q.start()) && end.equals(q.end())));
        var navigation = json.readTree(result.content()).at("/navigation/query");
        assertThat(navigation.path("start").asText()).isEqualTo(start.toString());
        assertThat(navigation.path("end").asText()).isEqualTo(end.toString());
    }

    @Test
    void rejectsScopeOverrideBeforeAnyQueries() {
        assertThatThrownBy(
                        () ->
                                tools.execute(
                                        task,
                                        new DiagnosticModel.Call(
                                                "id", "query_logs", "{\"service\":\"payments\"}"),
                                        () -> {}))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(readiness, logs);
    }

    @Test
    void noDataCarriesReadinessAndInwardRoundedScopeNotHealth() throws Exception {
        var target =
                new DataReadiness.Target(
                        "orders",
                        Instant.parse("2026-01-01T00:00:00.001Z"),
                        Instant.parse("2026-01-01T00:01:00.999Z"),
                        Set.of(DataReadiness.Signal.LOGS),
                        null);
        when(readiness.await(any(), any(), any()))
                .thenReturn(
                        new DataReadiness.Result(
                                DataReadiness.State.INSUFFICIENT_DATA,
                                target,
                                3,
                                2000,
                                Map.of(
                                        DataReadiness.Signal.LOGS,
                                        DataReadiness.Availability.NOT_OBSERVED)));
        when(logs.query(any())).thenReturn(new LogQueries.Page(List.of(), false, null, "NO_DATA"));
        var result =
                tools.execute(
                        task,
                        new DiagnosticModel.Call("id", "query_logs", "{\"keyword\":\"timeout\"}"),
                        () -> {});
        assertThat(result.hasObservations()).isFalse();
        assertThat(result.services()).isEmpty();
        var body = json.readTree(result.content());
        assertThat(body.get("readiness").asText()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(body.get("queryState").asText()).isEqualTo("NO_DATA");
        var query = ArgumentCaptor.forClass(LogQuery.class);
        verify(logs).query(query.capture());
        assertThat(query.getValue().start()).isEqualTo(target.start());
        assertThat(query.getValue().end()).isEqualTo(target.end());
        assertThat(query.getValue().service()).isEqualTo("orders");
    }
}

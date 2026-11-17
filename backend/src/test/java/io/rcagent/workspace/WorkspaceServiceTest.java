package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.*;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class WorkspaceServiceTest {
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    final WorkspaceStore store = mock(WorkspaceStore.class);
    final WorkspaceSandbox sandbox = mock(WorkspaceSandbox.class);

    WorkspaceService service(boolean enabled) {
        return new WorkspaceService(
                new WorkspaceProperties(enabled, "unix:///var/run/docker.sock", "trusted"),
                store,
                sandbox,
                new ObjectMapper());
    }

    final TaskView scope =
            new TaskView(
                    task,
                    "symptom",
                    "orders",
                    Instant.EPOCH,
                    Instant.EPOCH.plusSeconds(60),
                    "RUNNING",
                    "admin",
                    Instant.EPOCH,
                    null);

    @Test
    void disabledDoesNotTouchDockerOrPersistentSideEffectState() {
        assertThatThrownBy(
                        () ->
                                service(false)
                                        .tool(task, run)
                                        .execute(
                                                scope,
                                                new DiagnosticModel.Call("call", "workspace", "{}"),
                                                () -> {}))
                .extracting("code")
                .isEqualTo("WORKSPACE_DISABLED");
        verifyNoInteractions(store, sandbox);
        assertThat(service(false).capabilities(true, false))
                .isEqualTo(
                        new WorkspaceService.Capabilities(
                                false, false, "WORKSPACE_DISABLED", true, false));
        assertThat(service(true).capabilities(false, true))
                .isEqualTo(new WorkspaceService.Capabilities(true, true, null, false, true));
    }

    @Test
    void recordsIntentBeforeAllocatingAndReturnsNonObservationEvidence() {
        when(sandbox.execute(eq(task), eq(run), any(), any(), any()))
                .thenReturn(new WorkspaceSandbox.Result(0, "test", "", false, "EXITED", true));
        var result =
                service(true)
                        .tool(task, run)
                        .execute(
                                scope,
                                new DiagnosticModel.Call(
                                        "call",
                                        "workspace",
                                        "{\"kind\":\"SHELL\",\"path\":\"artifacts\",\"input\":\"echo"
                                            + " test\"}"),
                                () -> {});
        var order = inOrder(store, sandbox);
        order.verify(store).prepare(eq(task), eq(run), any(), any());
        order.verify(sandbox).ensure(eq(task), eq(run), any());
        order.verify(sandbox).execute(eq(task), eq(run), any(), any(), any());
        order.verify(store).finish(eq(task), eq(run), any(), any());
        assertThat(result.source()).isEqualTo("WORKSPACE");
        assertThat(result.hasObservations()).isFalse();
    }

    @Test
    void oneCleanedOperationCannotReleaseVolumesWhileAnotherRemainsPending() {
        var session =
                new WorkspaceSessionMapper.Session(
                        run,
                        task,
                        "CLEANUP_PENDING",
                        "holder",
                        "holder-id",
                        "materials",
                        "artifacts",
                        Instant.EPOCH,
                        Instant.EPOCH);
        when(store.find(task, run)).thenReturn(Optional.of(session));
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var firstRow =
                new WorkspaceMapper.Row(
                        first,
                        task,
                        run,
                        "SHELL",
                        "artifacts",
                        "{}",
                        "UNCERTAIN",
                        "rcagent-job-" + first,
                        "first-id",
                        "PENDING",
                        null,
                        Instant.EPOCH,
                        null);
        var secondRow =
                new WorkspaceMapper.Row(
                        second,
                        task,
                        run,
                        "SHELL",
                        "artifacts",
                        "{}",
                        "UNCERTAIN",
                        "rcagent-job-" + second,
                        null,
                        "PENDING",
                        null,
                        Instant.EPOCH,
                        null);
        when(store.pendingCleanup(task, run))
                .thenReturn(Optional.of(firstRow), Optional.of(secondRow));
        when(sandbox.cleanupRegistered(firstRow)).thenReturn(true);
        service(true).cleanup(task, run);
        verify(store).cleanupPending(first, "first-id");
        verify(sandbox, never()).cleanup(any());
    }

    @Test
    void rejectsNetworkTargetAndForgedApprovalClassificationBeforeAnyIntent() {
        for (String extra :
                List.of(
                        "\"networkTarget\":\"docs.example.org:443\"",
                        "\"networkTarget\":null",
                        "\"requiresApproval\":false",
                        "\"readOnly\":true")) {
            String input =
                    "{\"kind\":\"SHELL\",\"path\":\"artifacts\",\"input\":\"printf ok\","
                            + extra
                            + "}";
            assertThatThrownBy(
                            () ->
                                    service(true)
                                            .tool(task, run)
                                            .execute(
                                                    scope,
                                                    new DiagnosticModel.Call(
                                                            "call", "workspace", input),
                                                    () -> {}))
                    .extracting("code")
                    .isEqualTo("WORKSPACE_INPUT_INVALID");
        }
        verifyNoInteractions(store, sandbox);
    }

    @Test
    void approvalClassificationIsDerivedOnlyFromValidatedKind() {
        var service = service(true);
        for (var kind : WorkspaceOperation.Kind.values()) {
            String input =
                    kind == WorkspaceOperation.Kind.SHELL || kind == WorkspaceOperation.Kind.WRITE
                            ? ",\"input\":\"text\""
                            : "";
            var operation =
                    service.parse(
                            "{\"kind\":\"" + kind + "\",\"path\":\"artifacts/file\"" + input + "}");
            assertThat(operation.requiresApproval())
                    .isEqualTo(
                            kind == WorkspaceOperation.Kind.WRITE
                                    || kind == WorkspaceOperation.Kind.SHELL);
            assertThat(service.requiresConfirmation(kind)).isEqualTo(operation.requiresApproval());
        }
    }

    @Test
    void failedAllocationIsRecordedUncertainAndNotExecuted() {
        doThrow(new IllegalStateException("allocation failed"))
                .when(sandbox)
                .ensure(eq(task), eq(run), any());
        assertThatThrownBy(
                        () ->
                                service(true)
                                        .tool(task, run)
                                        .execute(
                                                scope,
                                                new DiagnosticModel.Call(
                                                        "call",
                                                        "workspace",
                                                        "{\"kind\":\"LIST\",\"path\":\"materials\"}"),
                                                () -> {}))
                .isInstanceOf(IllegalStateException.class);
        verify(store)
                .finish(
                        eq(task),
                        eq(run),
                        any(),
                        argThat(
                                result ->
                                        !result.cleaned()
                                                && result.termination()
                                                        .equals("EXECUTION_UNCERTAIN")));
        verify(sandbox, never()).execute(any(), any(), any(), any(), any());
    }
}

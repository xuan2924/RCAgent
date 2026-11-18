package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.AgentMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.SchedulingProperties;

import org.junit.jupiter.api.Test;

import java.util.*;

class WorkspaceJournalTest {
    final WorkspaceMapper mapper = mock(WorkspaceMapper.class);
    final AgentMapper leases = mock(AgentMapper.class);
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID(), operation = UUID.randomUUID();
    final org.springframework.context.ApplicationEventPublisher events = mock(org.springframework.context.ApplicationEventPublisher.class);
    final WorkspaceStore journal =
            new WorkspaceStore(
                    mapper,
                    mock(WorkspaceSessionMapper.class),
                    leases,
                    mock(io.rcagent.task.TaskMapper.class),
                    new SchedulingProperties(60, 600, 3, "tasks"),
                    new ObjectMapper(), events);

    @Test
    void marksUnsafeBeforePersistingOperationAndRequiresLiveLease() {
        when(leases.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(leases.active(task, run, 600, false)).thenReturn(Optional.of(task));
        when(mapper.unsafe(task, run)).thenReturn(1);
        journal.prepare(
                task,
                run,
                operation,
                new WorkspaceOperation(
                        WorkspaceOperation.Kind.SHELL,
                        new WorkspacePath("artifacts"),
                        "echo test",
                        1));
        verify(events).publishEvent(new io.rcagent.agent.TaskEventCreated(task));
        var order = inOrder(mapper);
        order.verify(mapper).unsafe(task, run);
        order.verify(mapper)
                .prepare(
                        eq(operation),
                        eq(task),
                        eq(run),
                        eq("SHELL"),
                        eq("artifacts"),
                        contains("echo test"));
        when(leases.active(task, run, 600, false)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> journal.reserve(task, run, operation, "rcagent-job-" + operation))
                .isInstanceOf(BusinessException.class);
        verify(mapper, never()).reserve(any(), any(), any(), anyString());
    }

    @Test
    void approvedChildCanPrepareAndFinishWhileSiblingWaitsWithoutFalseUnsafeState() {
        var status = new java.util.concurrent.atomic.AtomicReference<>("WAITING_APPROVAL");
        var unsafe = new java.util.concurrent.atomic.AtomicBoolean();
        var outstanding = new HashSet<UUID>();
        when(leases.active(eq(task), eq(run), eq(600), anyBoolean()))
                .thenAnswer(
                        call ->
                                Set.of("RUNNING", "WAITING_APPROVAL").contains(status.get())
                                        ? Optional.of(task)
                                        : Optional.empty());
        when(mapper.unsafe(task, run))
                .thenAnswer(
                        call -> {
                            unsafe.set(true);
                            return 1;
                        });
        when(mapper.prepare(any(), eq(task), eq(run), anyString(), anyString(), anyString()))
                .thenAnswer(
                        call -> {
                            outstanding.add(call.getArgument(0));
                            return 1;
                        });
        when(mapper.finish(any(), eq(task), eq(run), anyString(), eq("COMPLETED")))
                .thenAnswer(
                        call -> {
                            outstanding.remove(call.getArgument(0));
                            return 1;
                        });
        when(mapper.safe(task, run))
                .thenAnswer(
                        call -> {
                            if (outstanding.isEmpty()) unsafe.set(false);
                            return 1;
                        });
        var request =
                new WorkspaceOperation(
                        WorkspaceOperation.Kind.SHELL,
                        new WorkspacePath("artifacts"),
                        "printf ok",
                        1);
        // A's approval consumed; B still pending, so the parent remains WAITING_APPROVAL.
        journal.prepare(task, run, operation, request);
        assertThat(unsafe).isTrue();
        journal.finish(
                task,
                run,
                operation,
                new WorkspaceSandbox.Result(0, "ok", "", false, "EXITED", true));
        assertThat(unsafe).isFalse();
        // A starts RUNNING; B requests approval while A is executing.
        status.set("RUNNING");
        UUID next = UUID.randomUUID();
        journal.prepare(task, run, next, request);
        status.set("WAITING_APPROVAL");
        journal.finish(
                task, run, next, new WorkspaceSandbox.Result(0, "ok", "", false, "EXITED", true));
        assertThat(unsafe).isFalse();
        assertThat(status).hasValue("WAITING_APPROVAL");
    }

    @Test
    void noSubmissionCleanupAndBeginCreateHaveExactlyOneWinnerInEitherOrder() {
        for (boolean cleanupFirst : List.of(true, false)) {
            var started = new java.util.concurrent.atomic.AtomicBoolean();
            var cleaned = new java.util.concurrent.atomic.AtomicBoolean();
            when(mapper.beginCreate(operation))
                    .thenAnswer(
                            call -> {
                                if (cleaned.get() || started.get()) return 0;
                                started.set(true);
                                return 1;
                            });
            when(mapper.cleanUnstarted(operation))
                    .thenAnswer(
                            call -> {
                                if (started.get() || cleaned.get()) return 0;
                                cleaned.set(true);
                                return 1;
                            });
            if (cleanupFirst) {
                assertThat(journal.cleanUnstarted(operation)).isTrue();
                assertThatThrownBy(() -> journal.beginCreate(operation))
                        .isInstanceOf(BusinessException.class);
                assertThat(started).isFalse();
            } else {
                journal.beginCreate(operation);
                assertThat(journal.cleanUnstarted(operation)).isFalse();
                assertThat(cleaned).isFalse();
            }
        }
    }

    @Test
    void unknownResultOrFailedCleanupDoesNotClearReplayGuard() {
        when(mapper.finish(eq(operation), eq(task), eq(run), anyString(), anyString()))
                .thenReturn(1);
        journal.finish(
                task,
                run,
                operation,
                new WorkspaceSandbox.Result(0, "", "", false, "EXITED", false));
        verify(mapper).finish(eq(operation), eq(task), eq(run), anyString(), eq("UNCERTAIN"));
        verify(mapper, never()).safe(any(), any());
    }

    @Test
    void knownResultCanOnlyClearGuardThroughPersistedOutstandingSetCheck() throws Exception {
        when(mapper.finish(eq(operation), eq(task), eq(run), anyString(), anyString()))
                .thenReturn(1);
        journal.finish(
                task,
                run,
                operation,
                new WorkspaceSandbox.Result(0, "", "", false, "EXITED", true));
        verify(mapper).safe(task, run);
        var configuration = new org.apache.ibatis.session.Configuration();
        configuration
                .getTypeHandlerRegistry()
                .register(io.rcagent.common.mybatis.UuidTypeHandler.class);
        try (var stream =
                getClass().getClassLoader().getResourceAsStream("mappers/WorkspaceMapper.xml")) {
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(
                            stream,
                            configuration,
                            "mappers/WorkspaceMapper.xml",
                            configuration.getSqlFragments())
                    .parse();
        }
        String safe =
                configuration
                        .getMappedStatement(WorkspaceMapper.class.getName() + ".safe")
                        .getBoundSql(Map.of("task", task, "run", run))
                        .getSql();
        assertThat(
                        configuration
                                .getMappedStatement(
                                        WorkspaceMapper.class.getName() + ".cleanUnstarted")
                                .getBoundSql(Map.of())
                                .getSql())
                .contains(
                        "NOT creation_started", "container_id IS NULL", "cleanup_state='PENDING'");
        assertThat(
                        configuration
                                .getMappedStatement(
                                        WorkspaceMapper.class.getName() + ".beginCreate")
                                .getBoundSql(Map.of())
                                .getSql())
                .contains("NOT creation_started", "cleanup_state='PENDING'");
        String unsafe =
                configuration
                        .getMappedStatement(WorkspaceMapper.class.getName() + ".unsafe")
                        .getBoundSql(Map.of("task", task, "run", run))
                        .getSql();
        assertThat(unsafe)
                .contains(
                        "status IN ('RUNNING','WAITING_APPROVAL')",
                        "lease_token=?",
                        "lease_until>clock_timestamp()");
        assertThat(safe)
                .contains(
                        "NOT EXISTS",
                        "'PREPARED','EXECUTING','UNCERTAIN'",
                        "cleanup_state='PENDING'",
                        "lease_token=?",
                        "status IN ('RUNNING','WAITING_APPROVAL')",
                        "lease_until>clock_timestamp()");
    }
}

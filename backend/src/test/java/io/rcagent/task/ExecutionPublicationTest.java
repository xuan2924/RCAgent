package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import java.util.*;

/**
 * Short-transaction ordering contract; real lock-wait regression requires PostgreSQL authorization.
 */
class ExecutionPublicationTest {
    @Test
    void completionChecksExpiryOnlyAfterAcquiringOwnershipLock() {
        var mapper = mock(TaskMapper.class);
        var store =
                new MyBatisExecutionStore(mapper, SchedulingProperties.defaults(),
                        io.rcagent.outbox.OutboundEventRecorder.noop());
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(mapper.lockExecution(task, run)).thenReturn(Optional.of(task));
        when(mapper.finish(task, run, "COMPLETED", null)).thenReturn(0);
        assertThat(store.finish(task, run, "COMPLETED", null)).isFalse();
        var order = inOrder(mapper);
        order.verify(mapper).lockExecution(task, run);
        order.verify(mapper).finish(task, run, "COMPLETED", null);
    }

    @Test
    void defaultClaimPathTakesOnlyPerServiceLocks() {
        var mapper = mock(TaskMapper.class);
        var store =
                new MyBatisExecutionStore(mapper, SchedulingProperties.defaults(),
                        io.rcagent.outbox.OutboundEventRecorder.noop());
        when(mapper.queuedServices(3, 1)).thenReturn(List.of("orders"));
        when(mapper.claimBatch(3, 1, List.of("orders"))).thenReturn(List.of());

        assertThat(store.claimBatch(3)).isEmpty();

        verify(mapper).expireQueued();
        verify(mapper).lockService("orders");
        verify(mapper, never()).lockClaim();
        verify(mapper, never()).activeRuns();
    }

    @Test
    void positiveGlobalCapSerializesClaimsAndStopsWhenFull() {
        var mapper = mock(TaskMapper.class);
        var settings =
                new SchedulingProperties(600, 4, 1, 3, 8, 56, 5, 10, WakeupMode.POLLING, true);
        var store =
                new MyBatisExecutionStore(mapper, settings, io.rcagent.outbox.OutboundEventRecorder.noop());
        when(mapper.activeRuns()).thenReturn(3);

        assertThat(store.claimBatch(4)).isEmpty();

        verify(mapper).lockClaim();
        verify(mapper, never()).queuedServices(anyInt(), anyInt());
    }

    @Test
    void cancellationOrNewOwnerPreventsPublicationAttempt() {
        var mapper = mock(TaskMapper.class);
        var store =
                new MyBatisExecutionStore(mapper, SchedulingProperties.defaults(),
                        io.rcagent.outbox.OutboundEventRecorder.noop());
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(mapper.lockExecution(task, run)).thenReturn(Optional.empty());
        assertThat(store.finish(task, run, "COMPLETED", null)).isFalse();
        verify(mapper).lockExecution(task, run);
        verifyNoMoreInteractions(mapper);
    }
}

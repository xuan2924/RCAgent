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
                new MyBatisExecutionStore(mapper, new SchedulingProperties(60, 600, 3, "tasks"));
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(mapper.lockExecution(task, run)).thenReturn(Optional.of(task));
        when(mapper.finish(task, run, "COMPLETED", null, 600)).thenReturn(0);
        assertThat(store.finish(task, run, "COMPLETED", null)).isFalse();
        var order = inOrder(mapper);
        order.verify(mapper).lockExecution(task, run);
        order.verify(mapper).finish(task, run, "COMPLETED", null, 600);
    }

    @Test
    void cancellationOrNewOwnerPreventsPublicationAttempt() {
        var mapper = mock(TaskMapper.class);
        var store =
                new MyBatisExecutionStore(mapper, new SchedulingProperties(60, 600, 3, "tasks"));
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(mapper.lockExecution(task, run)).thenReturn(Optional.empty());
        assertThat(store.finish(task, run, "COMPLETED", null)).isFalse();
        verify(mapper).lockExecution(task, run);
        verifyNoMoreInteractions(mapper);
    }
}

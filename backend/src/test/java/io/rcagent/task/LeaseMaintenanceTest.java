package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class LeaseMaintenanceTest {
    @Test
    void renewsAllLocalLeasesInOneBatchAndInterruptsOnlyRejectedTokens() {
        var execution = mock(TaskExecution.class);
        var mapper = mock(TaskMapper.class);
        var store = mock(MyBatisExecutionStore.class);
        UUID valid = UUID.randomUUID(), lost = UUID.randomUUID();
        var tokens = Set.of(valid, lost);
        when(execution.activeTokens()).thenReturn(tokens);
        when(mapper.renewActive(tokens, 60, 600)).thenReturn(List.of(valid));
        new LeaseMaintenance(
                        execution, mapper, store, new SchedulingProperties(60, 600, 3, "diagnosis"))
                .maintain();
        verify(execution).interruptLostLeases(tokens, Set.of(valid));
        verify(store).recover();
    }

    @Test
    void databaseFailureDoesNotInventRenewedLeasesOrRunRecovery() {
        var execution = mock(TaskExecution.class);
        var mapper = mock(TaskMapper.class);
        var store = mock(MyBatisExecutionStore.class);
        when(execution.activeTokens()).thenReturn(Set.of(UUID.randomUUID()));
        when(mapper.renewActive(anySet(), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("offline"));
        assertThatThrownBy(
                        () ->
                                new LeaseMaintenance(
                                                execution,
                                                mapper,
                                                store,
                                                new SchedulingProperties(60, 600, 3, "diagnosis"))
                                        .maintain())
                .isInstanceOf(IllegalStateException.class);
        verify(store, never()).recover();
    }
}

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
        var runIds = Set.of(valid, lost);
        when(execution.activeRunIds()).thenReturn(runIds);
        when(mapper.renewActive(runIds)).thenReturn(List.of(valid));
        new LeaseMaintenance(
                        execution, mapper, store, SchedulingProperties.defaults())
                .maintain();
        verify(execution).interruptLostLeases(runIds, Set.of(valid));
        verify(store).recover();
    }

    @Test
    void databaseFailureDoesNotInventRenewedLeasesOrRunRecovery() {
        var execution = mock(TaskExecution.class);
        var mapper = mock(TaskMapper.class);
        var store = mock(MyBatisExecutionStore.class);
        when(execution.activeRunIds()).thenReturn(Set.of(UUID.randomUUID()));
        when(mapper.renewActive(anySet()))
                .thenThrow(new IllegalStateException("offline"));
        assertThatThrownBy(
                        () ->
                                new LeaseMaintenance(
                                                execution,
                                                mapper,
                                                store,
                                                SchedulingProperties.defaults())
                                        .maintain())
                .isInstanceOf(IllegalStateException.class);
        verify(store, never()).recover();
    }
}

package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.rcagent.common.BusinessException;
import io.rcagent.task.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class RemediationServiceTest {
    final UUID task = UUID.randomUUID(),
            run = UUID.randomUUID(),
            epoch = UUID.randomUUID(),
            id = UUID.randomUUID();
    final TaskService tasks = mock(TaskService.class);
    final TaskMapper taskMapper = mock(TaskMapper.class);
    final RemediationMapper reports = mock(RemediationMapper.class);
    final MockControl control = mock(MockControl.class);
    final RemediationStore store = mock(RemediationStore.class);
    final RemediationService service =
            new RemediationService(tasks, taskMapper, reports, control, store);
    final RemediationService.Confirmation input =
            new RemediationService.Confirmation(id, run, epoch, 3, true);

    RemediationMapper.Row row(String state) {
        return new RemediationMapper.Row(
                id,
                task,
                run,
                "RESTORE_MOCK_OUTPUT",
                "mock-orders",
                epoch,
                3,
                state,
                "real-admin",
                Instant.EPOCH,
                null,
                null,
                null);
    }

    @BeforeEach
    void setup() {
        when(tasks.get(task))
                .thenReturn(
                        new TaskView(
                                task,
                                "symptom",
                                "mock-orders",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(60),
                                "COMPLETED",
                                "admin",
                                Instant.EPOCH,
                                null));
        when(taskMapper.completedRun(task)).thenReturn(Optional.of(run));
        when(reports.reportExists(task, run)).thenReturn(true);
        when(control.configured()).thenReturn(true);
        when(control.snapshot())
                .thenReturn(
                        new MockControl.State(
                                epoch, 3, MockControl.Phase.POOL_TIMEOUT, Instant.EPOCH));
        when(store.find(task, id)).thenReturn(Optional.empty());
        when(store.prepare(task, input, "real-admin"))
                .thenReturn(new RemediationStore.Prepared(row("EXECUTING"), true));
        when(store.finish(eq(task), eq(id), any()))
                .thenAnswer(call -> row(((MockControl.Result) call.getArgument(2)).state()));
    }

    @Test
    void unconfirmedOperationNeverTouchesRemoteOrPersistence() {
        assertThatThrownBy(
                        () ->
                                service.confirm(
                                        task,
                                        new RemediationService.Confirmation(
                                                id, run, epoch, 3, false),
                                        "real-admin"))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(control, store);
    }

    @Test
    void persistsIntentBeforeRestorationAndOnlyConfirmsExecutionNotRecovery() {
        var applied =
                new MockControl.State(
                        epoch, 4, MockControl.Phase.NORMAL, Instant.EPOCH.plusSeconds(1));
        when(control.restore(id, epoch, 3))
                .thenReturn(
                        new MockControl.Result(
                                "APPLIED",
                                new MockControl.Receipt(id, applied, applied, true, false)));
        assertThat(service.confirm(task, input, "real-admin").state()).isEqualTo("APPLIED");
        var order = inOrder(store, control);
        order.verify(store).prepare(task, input, "real-admin");
        order.verify(control).restore(id, epoch, 3);
        order.verify(store).finish(eq(task), eq(id), any());
    }

    @Test
    void everyNonNormalPhaseCanBeRestoredWithTheSameFencedAction() {
        var applied=new MockControl.State(epoch,4,MockControl.Phase.NORMAL,Instant.EPOCH.plusSeconds(1));
        when(control.restore(id,epoch,3)).thenReturn(new MockControl.Result("APPLIED",new MockControl.Receipt(id,applied,applied,true,false)));
        for(var phase:MockControl.Phase.values()) {
            when(control.snapshot()).thenReturn(new MockControl.State(epoch,3,phase,Instant.EPOCH));
            if(phase==MockControl.Phase.NORMAL)
                assertThatThrownBy(() -> service.confirm(task,input,"real-admin")).isInstanceOf(BusinessException.class);
            else assertThat(service.confirm(task,input,"real-admin").state()).isEqualTo("APPLIED");
        }
    }

    @Test
    void uncertainOrCompletedRequestsAreNeverReplayed() {
        for (String state : List.of("APPLIED", "UNCERTAIN", "EXECUTING", "REJECTED")) {
            when(store.find(task, id)).thenReturn(Optional.of(row(state)));
            assertThat(service.confirm(task, input, "real-admin").state()).isEqualTo(state);
        }
        verifyNoInteractions(control);
        verify(store, never()).prepare(any(), any(), any());
    }

    @Test
    void duplicateIdWithDifferentParametersIsRejected() {
        when(store.find(task, id)).thenReturn(Optional.of(row("APPLIED")));
        assertThatThrownBy(
                        () ->
                                service.confirm(
                                        task,
                                        new RemediationService.Confirmation(
                                                id, run, epoch, 4, true),
                                        "real-admin"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REMEDIATION_ID_REUSED");
        verifyNoInteractions(control);
    }

    @Test
    void sourceChangeOrRealBusinessTargetCannotExecute() {
        when(control.snapshot())
                .thenReturn(
                        new MockControl.State(
                                UUID.randomUUID(),
                                3,
                                MockControl.Phase.POOL_TIMEOUT,
                                Instant.EPOCH));
        assertThatThrownBy(() -> service.confirm(task, input, "real-admin"))
                .isInstanceOf(BusinessException.class);
        when(tasks.get(task))
                .thenReturn(
                        new TaskView(
                                task,
                                "symptom",
                                "real-orders",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(60),
                                "COMPLETED",
                                "admin",
                                Instant.EPOCH,
                                null));
        assertThatThrownBy(() -> service.confirm(task, input, "real-admin"))
                .isInstanceOf(BusinessException.class);
        verify(control, never()).restore(any(), any(), anyLong());
        verify(store, never()).prepare(any(), any(), any());
    }

    @Test
    void timeoutOrBadReceiptRemainsUncertainAndDoesNotLeakErrorText() {
        when(control.restore(id, epoch, 3))
                .thenThrow(new IllegalStateException("credential-secret"));
        assertThat(service.confirm(task, input, "real-admin").state()).isEqualTo("UNCERTAIN");
        doReturn(new MockControl.Result("APPLIED", null)).when(control).restore(id, epoch, 3);
        assertThat(service.confirm(task, input, "real-admin").state()).isEqualTo("UNCERTAIN");
    }

    @Test
    void targetedActionRoutesToExecuteAndAcceptsNonNormalAppliedReceiptForIndependentVerification() {
        var targeted =
                new RemediationService.Confirmation(
                        id, run, epoch, 3, true, "EXPAND_DB_POOL");
        when(control.snapshot())
                .thenReturn(
                        new MockControl.State(
                                epoch, 3, MockControl.Phase.DOWNSTREAM_SLOW_CASCADE, Instant.EPOCH));
        var row =
                new RemediationMapper.Row(
                        id, task, run, "EXPAND_DB_POOL", "mock-orders", epoch, 3, "EXECUTING",
                        "real-admin", Instant.EPOCH, null, null, null);
        when(store.prepare(task, targeted, "real-admin"))
                .thenReturn(new RemediationStore.Prepared(row, true));
        // Wrong action applied on control plane: revision increments, fault stays active until VerificationWorker checks ClickHouse.
        var stillFaulting =
                new MockControl.State(
                        epoch, 4, MockControl.Phase.DOWNSTREAM_SLOW_CASCADE, Instant.EPOCH.plusSeconds(1));
        when(control.execute(id, epoch, 3, "EXPAND_DB_POOL"))
                .thenReturn(
                        new MockControl.Result(
                                "APPLIED",
                                new MockControl.Receipt(id, stillFaulting, stillFaulting, true, false)));
        assertThat(service.confirm(task, targeted, "real-admin").state()).isEqualTo("APPLIED");
        verify(control).execute(id, epoch, 3, "EXPAND_DB_POOL");
        verify(control, never()).restore(any(), any(), anyLong());
    }

    @Test
    void lostConcurrentClaimDoesNotCallControlTwice() {
        when(store.prepare(task, input, "real-admin"))
                .thenReturn(new RemediationStore.Prepared(row("EXECUTING"), false));
        assertThat(service.confirm(task, input, "real-admin").state()).isEqualTo("EXECUTING");
        verify(control, never()).restore(any(), any(), anyLong());
    }
}

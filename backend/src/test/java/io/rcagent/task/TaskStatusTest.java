package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

class TaskStatusTest {
    @Test
    void manualAttentionKeepsInvestigationOpenWithoutLeaseOrRecovery() {
        var status = TaskStatus.fromWire("NEEDS_ATTENTION");
        assertThat(status.canReceiveAlertContext()).isTrue();
        assertThat(status.canBeClaimed()).isFalse();
        assertThat(status.canHoldLease()).isFalse();
        assertThat(status.canCancel()).isFalse();
        assertThat(status.canResumeQueryEvidence(true, 1, 3)).isFalse();
    }

    @Test
    void approvalWaitingRetainsLeaseButCannotResumeQueryEvidence() {
        assertThat(TaskStatus.WAITING_APPROVAL.canHoldLease()).isTrue();
        assertThat(TaskStatus.WAITING_APPROVAL.canCancel()).isTrue();
        assertThat(TaskStatus.WAITING_APPROVAL.canResumeQueryEvidence(true, 1, 3)).isFalse();
        assertThat(TaskStatus.RUNNING.canResumeQueryEvidence(true, 1, 3)).isTrue();
        assertThat(TaskStatus.RUNNING.canResumeQueryEvidence(false, 1, 3)).isFalse();
        assertThat(TaskStatus.RUNNING.canResumeQueryEvidence(true, 3, 3)).isFalse();
    }

    @Test
    void unknownWireStatesCannotAcquirePermissions() {
        for (var status :
                new TaskStatus[] {TaskStatus.fromWire(null), TaskStatus.fromWire("future")}) {
            assertThat(status).isEqualTo(TaskStatus.UNKNOWN);
            assertThat(status.canReceiveAlertContext()).isFalse();
            assertThat(status.canBeClaimed()).isFalse();
            assertThat(status.canHoldLease()).isFalse();
            assertThat(status.canCancel()).isFalse();
            assertThat(status.isExecutionOutcome()).isFalse();
        }
    }
}

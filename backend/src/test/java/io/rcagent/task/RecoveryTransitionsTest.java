package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import java.util.*;

/** Stateful storage substitute for the recovery SQL contract, not a PostgreSQL execution proof. */
class RecoveryTransitionsTest {
    static final class State {
        String status = "RUNNING", failure;
        int attempts = 1, notifications;
        boolean safe = true, expired = true;
        UUID lease = UUID.randomUUID(), source, adopted;

        int recover(int maximum) {
            if (!expired || !Set.of("RUNNING", "WAITING_APPROVAL").contains(status)) return 0;
            UUID oldLease = lease;
            boolean canResume = safe && status.equals("RUNNING") && attempts < maximum;
            if (!safe) {
                status = "NEEDS_ATTENTION";
                failure = "SIDE_EFFECT_UNCERTAIN";
            } else if (status.equals("WAITING_APPROVAL")) {
                status = "FAILED";
                failure = "APPROVAL_INTERRUPTED";
            } else if (attempts >= maximum) {
                status = "FAILED";
                failure = "RETRY_EXHAUSTED";
            } else {
                status = "QUEUED";
                failure = "LEASE_INTERRUPTED";
            }
            source = canResume ? (adopted == null && source != null ? source : oldLease) : null;
            adopted = null;
            lease = null;
            if (status.equals("QUEUED")) {
                notifications++;
                return 1;
            }
            return 0;
        }

        void claim() {
            assertThat(status).isEqualTo("QUEUED");
            status = "RUNNING";
            lease = UUID.randomUUID();
            attempts++;
        }
    }

    MyBatisExecutionStore store(State state) {
        var mapper = mock(TaskMapper.class);
        when(mapper.recover(3, 600)).thenAnswer(invocation -> state.recover(3));
        return new MyBatisExecutionStore(mapper, new SchedulingProperties(60, 600, 3, "tasks"));
    }

    @Test
    void repeatedRecoveryNotifiesOnceAndInterruptionBeforeAdoptionKeepsEarlierSource() {
        var state = new State();
        var store = store(state);
        UUID initial = state.lease;
        assertThat(store.recover()).isEqualTo(1);
        assertThat(store.recover()).isZero();
        assertThat(state.notifications).isEqualTo(1);
        state.claim();
        assertThat(state.attempts).isEqualTo(2);
        store.recover();
        assertThat(state.source).isEqualTo(initial);
        state.claim();
        store.recover();
        assertThat(state.status).isEqualTo("FAILED");
        assertThat(state.failure).isEqualTo("RETRY_EXHAUSTED");
    }

    @Test
    void interruptionAfterAdoptionSelectsNewRunContainingCopiedAndFreshEvidence() {
        var state = new State();
        var store = store(state);
        store.recover();
        state.claim();
        state.adopted = state.source;
        UUID second = state.lease;
        store.recover();
        assertThat(state.source).isEqualTo(second);
    }

    @Test
    void cancelledApprovalWaitingAndUncertainSideEffectNeverRequeue() {
        for (String status : List.of("CANCELLED", "WAITING_APPROVAL", "RUNNING")) {
            var state = new State();
            state.status = status;
            if (status.equals("RUNNING")) state.safe = false;
            var store = store(state);
            assertThat(store.recover()).isZero();
            assertThat(store.recover()).isZero();
            assertThat(state.notifications).isZero();
            assertThat(state.source).isNull();
            assertThat(state.status)
                    .isEqualTo(
                            status.equals("CANCELLED")
                                    ? "CANCELLED"
                                    : status.equals("WAITING_APPROVAL")
                                            ? "FAILED"
                                            : "NEEDS_ATTENTION");
        }
    }

    @Test
    void liveLeaseIsNotRecovered() {
        var state = new State();
        state.expired = false;
        assertThat(store(state).recover()).isZero();
        assertThat(state.status).isEqualTo("RUNNING");
    }
}

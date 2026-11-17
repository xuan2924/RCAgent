package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class TaskExecutionTest {
    @Test
    void duplicateDeliveryDoesNotExecuteTwice() {
        var leases = new LeaseFake();
        int[] calls = {0};
        var worker = new TaskExecution(leases, (id, token) -> calls[0]++);
        UUID id = UUID.randomUUID();
        worker.execute(id);
        worker.execute(id);
        assertThat(calls[0]).isEqualTo(1);
        assertThat(leases.state).isEqualTo("COMPLETED");
    }

    @Test
    void cancellationDuringExecutionCannotBeOverwrittenByCompletion() {
        var leases = new LeaseFake();
        var worker = new TaskExecution(leases, (id, token) -> leases.state = "CANCELLED");
        worker.execute(UUID.randomUUID());
        assertThat(leases.state).isEqualTo("CANCELLED");
    }

    @Test
    void expiredLeaseCannotComplete() {
        var leases = new LeaseFake();
        var worker = new TaskExecution(leases, (id, token) -> leases.valid = false);
        worker.execute(UUID.randomUUID());
        assertThat(leases.state).isEqualTo("RUNNING");
    }

    @Test
    void executionFailureIsPersistedWithoutRawExceptionSecrets() {
        var leases = new LeaseFake();
        var worker =
                new TaskExecution(
                        leases,
                        (id, token) -> {
                            throw new IllegalStateException("secret-value");
                        });
        worker.execute(UUID.randomUUID());
        assertThat(leases.state).isEqualTo("FAILED");
        assertThat(leases.failure).isEqualTo("EXECUTION_FAILED");
    }

    @Test
    void uncertainRootFailureAndAbsorbedChildFailureBothRequireAttentionInsteadOfPublication() {
        for (boolean throwRoot : List.of(true, false)) {
            var leases = new LeaseFake();
            new TaskExecution(
                            leases,
                            (id, token) -> {
                                leases.replaySafe =
                                        false; // Persistent workspace intent remains unresolved.
                                if (throwRoot) throw new IllegalStateException("root failure");
                                // A child may have failed while the parent still returns a report
                                // draft.
                            })
                    .execute(UUID.randomUUID());
            assertThat(leases.state).isEqualTo("NEEDS_ATTENTION");
            assertThat(leases.failure).isEqualTo("SIDE_EFFECT_UNCERTAIN");
            assertThat(leases.completedRun).isNull();
        }
    }

    @Test
    void staleHeartbeatSnapshotCannotInterruptAReusedThread() {
        var leases = org.mockito.Mockito.mock(ExecutionStore.class);
        org.mockito.Mockito.when(leases.claim(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> Optional.of(UUID.randomUUID()));
        var previous = new java.util.concurrent.atomic.AtomicReference<Set<UUID>>(Set.of());
        var execution = new java.util.concurrent.atomic.AtomicReference<TaskExecution>();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var worker =
                new TaskExecution(
                        leases,
                        (id, token) -> {
                            if (id.equals(first)) previous.set(execution.get().activeTokens());
                            else {
                                execution.get().interruptLostLeases(previous.get(), Set.of());
                                assertThat(Thread.currentThread().isInterrupted()).isFalse();
                            }
                        });
        execution.set(worker);
        worker.execute(first);
        worker.execute(second); // Same thread, different token after first completion.
        assertThat(worker.activeTokens()).isEmpty();
    }

    @Test
    void completionPersistenceFailurePropagatesWithoutWritingFailed() {
        var leases =
                new LeaseFake() {
                    @Override
                    public boolean finish(UUID id, UUID token, String status, String reason) {
                        if (status.equals("COMPLETED"))
                            throw new IllegalStateException("database unavailable");
                        return super.finish(id, token, status, reason);
                    }
                };
        var worker = new TaskExecution(leases, (id, token) -> {});
        assertThatThrownBy(() -> worker.execute(UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(leases.state).isEqualTo("RUNNING");
        assertThat(worker.activeTokens()).isEmpty();
    }

    static class LeaseFake implements ExecutionStore {
        String state = "QUEUED", failure;
        boolean valid = true, replaySafe = true;
        UUID token, completedRun;

        public void cancel(UUID id) {
            state = "CANCELLED";
        }

        public Optional<UUID> claim(UUID id) {
            if (!state.equals("QUEUED")) return Optional.empty();
            state = "RUNNING";
            token = UUID.randomUUID();
            return Optional.of(token);
        }

        public boolean heartbeat(UUID id, UUID owner) {
            return valid && state.equals("RUNNING") && owner.equals(token);
        }

        public boolean finish(UUID id, UUID owner, String next, String reason) {
            if (!heartbeat(id, owner)) return false;
            state = replaySafe ? next : "NEEDS_ATTENTION";
            failure = replaySafe ? reason : "SIDE_EFFECT_UNCERTAIN";
            completedRun = replaySafe && next.equals("COMPLETED") ? owner : null;
            return true;
        }
    }
}

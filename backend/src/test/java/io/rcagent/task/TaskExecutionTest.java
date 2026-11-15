package io.rcagent.task;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class TaskExecutionTest {
    @Test void duplicateDeliveryDoesNotExecuteTwice() {
        var leases = new LeaseFake();
        int[] calls = {0};
        var worker = new TaskExecution(leases, (id, token) -> calls[0]++);
        UUID id = UUID.randomUUID();
        worker.execute(id); worker.execute(id);
        assertThat(calls[0]).isEqualTo(1);
        assertThat(leases.state).isEqualTo("COMPLETED");
    }
    @Test void cancellationDuringExecutionCannotBeOverwrittenByCompletion() {
        var leases = new LeaseFake();
        var worker = new TaskExecution(leases, (id, token) -> leases.state = "CANCELLED");
        worker.execute(UUID.randomUUID());
        assertThat(leases.state).isEqualTo("CANCELLED");
    }
    @Test void expiredLeaseCannotComplete() {
        var leases = new LeaseFake();
        var worker = new TaskExecution(leases, (id, token) -> leases.valid = false);
        worker.execute(UUID.randomUUID());
        assertThat(leases.state).isEqualTo("RUNNING");
    }
    @Test void executionFailureIsPersistedWithoutRawExceptionSecrets() {
        var leases = new LeaseFake();
        var worker = new TaskExecution(leases, (id, token) -> { throw new IllegalStateException("secret-value"); });
        worker.execute(UUID.randomUUID());
        assertThat(leases.state).isEqualTo("FAILED");
        assertThat(leases.failure).isEqualTo("EXECUTION_FAILED");
    }
    static class LeaseFake implements ExecutionStore {
        String state = "QUEUED", failure; boolean valid = true; UUID token;
        public void cancel(UUID id) { state="CANCELLED"; }
        public Optional<UUID> claim(UUID id) { if (!state.equals("QUEUED")) return Optional.empty(); state="RUNNING"; token=UUID.randomUUID(); return Optional.of(token); }
        public boolean heartbeat(UUID id, UUID owner) { return valid && state.equals("RUNNING") && owner.equals(token); }
        public boolean finish(UUID id, UUID owner, String next, String reason) { if (!heartbeat(id,owner)) return false; state=next; failure=reason; return true; }
    }
}

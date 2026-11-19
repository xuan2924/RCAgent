package io.rcagent.remediation;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Closed catalog of predefined simulated remediation actions; no command/host supplied by the Agent
 * is accepted.
 */
public interface MockControl {
    Set<String> ALLOWED_ACTIONS =
            Set.of(
                    "EXPAND_DB_POOL",
                    "ISOLATE_SLOW_DOWNSTREAM",
                    "ROLLBACK_BAD_DEPLOY",
                    "RELIEVE_CPU_THROTTLE",
                    "RESTORE_MOCK_OUTPUT");

    enum Phase {
        NORMAL,
        POOL_TIMEOUT,
        DOWNSTREAM_SLOW_CASCADE,
        ERROR_SPIKE_BAD_DEPLOY,
        CPU_THROTTLE_PRESSURE,
        HEALTHY_NOISE_TRAFFIC
    }

    record State(UUID epoch, long revision, Phase phase, Instant changedAt) {
        public State {
            if (epoch == null
                    || revision < 0
                    || revision > 9007199254740991L
                    || phase == null
                    || changedAt == null)
                throw new IllegalArgumentException("Invalid simulated source state");
        }
    }

    record Receipt(
            UUID requestId,
            State appliedState,
            State currentState,
            boolean changed,
            boolean replayed) {
        public boolean matches(UUID request, UUID epoch, long revision) {
            return matches(request, epoch, revision, "RESTORE_MOCK_OUTPUT");
        }

        public boolean matches(UUID request, UUID epoch, long revision, String action) {
            boolean base =
                    request.equals(requestId)
                            && appliedState != null
                            && currentState != null
                            && epoch.equals(appliedState.epoch())
                            && appliedState.revision() == revision + 1
                            && changed;
            if (!base) return false;
            if (action == null || "RESTORE_MOCK_OUTPUT".equals(action)) {
                return appliedState.phase() == Phase.NORMAL;
            }
            return ALLOWED_ACTIONS.contains(action);
        }
    }

    record Result(String state, Receipt receipt) {}

    boolean configured();

    State snapshot();

    Result restore(UUID requestId, UUID epoch, long revision);

    default Result execute(UUID requestId, UUID epoch, long revision, String action) {
        throw new UnsupportedOperationException(
                "Targeted remediation action is not implemented by this MockControl adapter");
    }
}

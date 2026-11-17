package io.rcagent.remediation;

import java.time.Instant;
import java.util.UUID;

/**
 * Only this predefined simulated action exists; no command/host supplied by the Agent is accepted.
 */
public interface MockControl {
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
            return request.equals(requestId)
                    && appliedState != null
                    && currentState != null
                    && epoch.equals(appliedState.epoch())
                    && appliedState.phase() == Phase.NORMAL
                    && appliedState.revision() == revision + 1
                    && changed;
        }
    }

    record Result(String state, Receipt receipt) {}

    boolean configured();

    State snapshot();

    Result restore(UUID requestId, UUID epoch, long revision);
}
